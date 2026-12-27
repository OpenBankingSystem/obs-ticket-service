package ua.obs.ticket.application;

import java.nio.charset.StandardCharsets;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import ua.obs.ticket.domain.AuthorType;
import ua.obs.ticket.domain.MessageType;
import ua.obs.ticket.domain.Priority;
import ua.obs.ticket.domain.TicketException;
import ua.obs.ticket.domain.TicketStatus;
import ua.obs.ticket.persistence.repository.TicketRepository;
import ua.obs.ticket.web.dto.CreateTicketRequest;
import ua.obs.ticket.web.dto.GroupRequest;
import ua.obs.ticket.web.dto.ManagerRequest;
import ua.obs.ticket.web.dto.ReplyRequest;
import ua.obs.ticket.web.dto.RoutingRequest;
import ua.obs.ticket.web.dto.TopicRequest;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "ticket.jwt.issuer=https://issuer.test",
        "ticket.jwt.jwk-set-uri=https://issuer.test/jwks",
        "ticket.jwt.audience=ticket-tests"
})
class TicketFlowIntegrationTest {
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18")
            .withDatabaseName("tickets")
            .withUsername("ticket_test")
            .withPassword("ticket_test");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private TicketService tickets;
    @Autowired private TicketAdministration administration;
    @Autowired private AttachmentService attachments;
    @Autowired private TicketRepository ticketRepository;
    @Autowired private JdbcTemplate jdbc;

    private ClientCaller client;
    private UUID loansGroup;
    private UUID loansManager;

    @BeforeEach
    void setUp() {
        // Each service call commits separately, including calls from concurrent workers.
        jdbc.execute("TRUNCATE TABLE ticket.tickets, ticket.managers CASCADE");
        client = new ClientCaller(UUID.randomUUID(), UUID.randomUUID());
        loansGroup = administration.topics(null).stream()
                .filter(topic -> topic.code().equals("LOANS"))
                .findFirst().orElseThrow().defaultGroupId();
        loansManager = manager(loansGroup, true, false, null);
    }

    @Test
    void auditIsAtomicAndRollbackLeavesOnlyFailedAttempt() {
        jdbc.execute("ALTER TABLE ticket.audit_outbox ADD CONSTRAINT reject_new_ticket_audit CHECK (NOT (payload::jsonb->>'action'='TICKET_CREATED' AND payload::jsonb->>'outcome'='AUDIT_OUTCOME_SUCCESS')) NOT VALID");
        long before = jdbc.queryForObject("SELECT count(*) FROM ticket.tickets", Long.class);
        try {
            assertThrows(RuntimeException.class, () -> create(client, "LOANS"));
            assertEquals(before, jdbc.queryForObject("SELECT count(*) FROM ticket.tickets", Long.class));
            assertTrue(jdbc.queryForObject("SELECT count(*) FROM ticket.audit_outbox WHERE payload::jsonb->>'action'='TICKET_CREATED' AND payload::jsonb->>'outcome'='AUDIT_OUTCOME_FAILED'", Long.class) > 0);
        } finally { jdbc.execute("ALTER TABLE ticket.audit_outbox DROP CONSTRAINT reject_new_ticket_audit"); }
    }

    @Test
    void readStateAndManagerNoOpsDoNotCreateMutationFacts() {
        TicketView created = create(client, "LOANS");
        tickets.claim(created.id(), loansManager);
        TicketView read = tickets.markRead(created.id(), loansManager);
        long first = auditCount("TICKET_READ_STATE_CHANGED", created.id());
        assertEquals(1, first);
        assertEquals(read.version(), tickets.markRead(created.id(), loansManager).version());
        assertEquals(first, auditCount("TICKET_READ_STATE_CHANGED", created.id()));
        long managerFacts = auditCount("TICKET_MANAGER_CREATED", loansManager) + auditCount("TICKET_MANAGER_UPDATED", loansManager);
        ManagerView current = administration.managers(loansGroup).stream().filter(m -> m.id().equals(loansManager)).findFirst().orElseThrow();
        administration.syncManager(current.id(), new ua.obs.ticket.web.dto.ManagerRequest(current.groupId(), current.name(), current.email(), current.active(), current.onVacation(), current.maxConcurrentTickets()));
        assertEquals(managerFacts, auditCount("TICKET_MANAGER_CREATED", loansManager) + auditCount("TICKET_MANAGER_UPDATED", loansManager));
    }

    @Test
    void messagesHaveSeparateTechnicalFactsWithoutContent() {
        TicketView created = create(client, "LOANS");
        MessageView message = tickets.replyClient(created.id(), client, new ReplyRequest("audit-secret-message", null));
        assertEquals(1, auditCount("TICKET_MESSAGE_CREATED", message.id()));
        String payload = jdbc.queryForObject("SELECT payload FROM ticket.audit_outbox WHERE payload::jsonb->'resource'->>'id'=?", String.class, message.id().toString());
        assertFalse(payload.contains("audit-secret-message"));
        assertTrue(payload.contains(client.userId().toString()));
        assertEquals(client.companyId().toString(), jdbc.queryForObject("SELECT payload::jsonb->>'clientId' FROM ticket.audit_outbox WHERE payload::jsonb->'resource'->>'id'=?", String.class, message.id().toString()));
    }

    private long auditCount(String action, UUID id) {
        return jdbc.queryForObject("SELECT count(*) FROM ticket.audit_outbox WHERE payload::jsonb->>'action'=? AND payload::jsonb->'resource'->>'id'=?", Long.class, action, id.toString());
    }

    @Test
    void creditTicketRoutesToLoansAndPersistsCustomerManagerConversation() {
        TicketView created = create(client, "LOANS");
        assertEquals(TicketStatus.NEW, created.status());
        assertEquals(loansGroup, created.assignedGroupId());
        assertNull(created.assignedManagerId());
        assertEquals(Priority.NORMAL, created.priority());
        assertEquals(7, created.id().version(), "PostgreSQL must generate UUIDv7 identifiers");
        assertEquals(created.id(), tickets.queue(loansManager, 0, 20).getContent().getFirst().id());
        assertEquals(created.id(), tickets.listClient(client, null, null, 0, 20).getContent().getFirst().id());

        MessageView root = tickets.clientThread(created.id(), client, 0, 20).getContent().getFirst();
        assertEquals(AuthorType.USER, root.authorType());
        assertEquals(client.userId(), root.authorId());
        assertNull(root.parentMessageId());
        assertEquals("Потрібна консультація щодо кредиту", root.content());
        assertEquals(7, root.id().version());

        TicketView claimed = tickets.claim(created.id(), loansManager);
        assertEquals(TicketStatus.ASSIGNED, claimed.status());
        assertEquals(loansManager, claimed.assignedManagerId());
        assertNotNull(claimed.assignedAt());
        assertEquals(0, tickets.queue(loansManager, 0, 20).getTotalElements());
        assertEquals(1, tickets.listManager(loansManager, TicketStatus.ASSIGNED, null, 0, 20).getTotalElements());

        TicketView read = tickets.markRead(created.id(), loansManager);
        assertEquals(TicketStatus.IN_PROGRESS, read.status());
        assertNotNull(read.readAt());
        assertNotNull(read.responseTimeMinutes());
        assertTrue(read.responseTimeMinutes() >= 0);
        assertTrue(Math.abs(ChronoUnit.NANOS.between(read.readAt(),
                tickets.markRead(created.id(), loansManager).readAt())) < 1_000,
                "Repeated reads must preserve the first response time");

        MessageView managerReply = tickets.replyManager(created.id(), loansManager,
                new ReplyRequest("Які умови кредитування вас цікавлять?", root.id()));
        MessageView clientReply = tickets.replyClient(created.id(), client,
                new ReplyRequest("Цікавить кредит на обладнання", managerReply.id()));
        assertEquals(AuthorType.MANAGER, managerReply.authorType());
        assertEquals(loansManager, managerReply.authorId());
        assertEquals(root.id(), managerReply.parentMessageId());
        assertEquals(managerReply.id(), clientReply.parentMessageId());

        var conversation = tickets.clientThread(created.id(), client, 0, 20);
        assertEquals(3, conversation.getTotalElements());
        assertEquals(List.of(root.id(), managerReply.id(), clientReply.id()),
                conversation.getContent().stream().map(MessageView::id).toList());
        assertTrue(conversation.getContent().stream().noneMatch(MessageView::internalNote));
        assertEquals(1, tickets.clientThread(created.id(), client, 1, 2).getNumberOfElements());

        TicketView resolved = tickets.resolve(created.id(), loansManager, "Надано умови кредитування");
        assertEquals(TicketStatus.RESOLVED, resolved.status());
        assertNotNull(resolved.resolvedAt());
        TicketView closed = tickets.close(created.id(), client, 5, "Дякую за консультацію");
        assertEquals(TicketStatus.CLOSED, closed.status());
        assertEquals(5, closed.satisfactionRating());
        assertEquals("Дякую за консультацію", closed.userFeedback());
        assertNotNull(closed.closedAt());
        assertTrue(closed.version() > created.version());
        assertEquals(TicketStatus.CLOSED, ticketRepository.findById(created.id()).orElseThrow().getStatus());

        TicketStats managerStats = tickets.stats(loansManager);
        assertEquals(1, managerStats.total());
        assertEquals(0, managerStats.active());
        assertEquals(1, managerStats.closed());
        assertEquals(5.0, managerStats.averageSatisfaction());
        assertTrue(managerStats.averageResolutionMinutes() > 0,
                "Resolution time must remain in statistics after customer closure");
        TicketStats groupStats = tickets.groupStats(loansManager);
        assertEquals(1, groupStats.total());
        assertEquals(5.0, groupStats.averageSatisfaction());
    }

    @Test
    void queueAndTicketAccessAreIsolatedByActualManagerGroupAndClient() {
        TopicView customTopic = topic(null);
        UUID otherManager = manager(customTopic.defaultGroupId(), true, false, null);
        TicketView loanTicket = create(client, "LOANS");
        TicketView customTicket = create(stranger(), customTopic.code());

        assertEquals(List.of(loanTicket.id()), tickets.queue(loansManager, 0, 20).getContent().stream()
                .map(TicketView::id).toList());
        assertEquals(List.of(customTicket.id()), tickets.queue(otherManager, 0, 20).getContent().stream()
                .map(TicketView::id).toList());
        assertStatus(HttpStatus.FORBIDDEN, () -> tickets.claim(loanTicket.id(), otherManager));
        assertStatus(HttpStatus.FORBIDDEN, () -> tickets.getManager(loanTicket.id(), otherManager));
        assertStatus(HttpStatus.FORBIDDEN,
                () -> tickets.managerThread(loanTicket.id(), otherManager, 0, 20));
        assertStatus(HttpStatus.NOT_FOUND, () -> tickets.getClient(loanTicket.id(), stranger()));
        assertStatus(HttpStatus.NOT_FOUND,
                () -> tickets.replyClient(loanTicket.id(), stranger(), new ReplyRequest("Чуже звернення", null)));
        assertStatus(HttpStatus.NOT_FOUND,
                () -> tickets.close(loanTicket.id(), stranger(), 1, "Чужий клієнт"));
        assertEquals(TicketStatus.NEW, tickets.getClient(loanTicket.id(), client).status());
    }

    @Test
    void unassignedManagerCannotReplyAndAnotherManagerCannotModifyClaimedTicket() {
        UUID otherManager = manager(loansGroup, true, false, null);
        TicketView ticket = create(client, "LOANS");
        assertStatus(HttpStatus.FORBIDDEN,
                () -> tickets.replyManager(ticket.id(), loansManager, new ReplyRequest("Ще не призначено", null)));
        tickets.claim(ticket.id(), loansManager);

        assertStatus(HttpStatus.FORBIDDEN,
                () -> tickets.replyManager(ticket.id(), otherManager, new ReplyRequest("Чужий менеджер", null)));
        assertStatus(HttpStatus.FORBIDDEN, () -> tickets.reject(ticket.id(), otherManager, "Спам"));
        assertStatus(HttpStatus.FORBIDDEN, () -> tickets.resolve(ticket.id(), otherManager, "Вирішено"));
        assertStatus(HttpStatus.FORBIDDEN, () -> tickets.markRead(ticket.id(), otherManager));
        assertStatus(HttpStatus.FORBIDDEN, () -> tickets.note(ticket.id(), otherManager, "Чужа нотатка"));
        assertStatus(HttpStatus.FORBIDDEN, () -> tickets.reassign(ticket.id(), otherManager, loansManager));
        assertEquals(loansManager, tickets.getClient(ticket.id(), client).assignedManagerId());
        assertEquals(1, tickets.managerThread(ticket.id(), loansManager, 0, 20).getTotalElements());
    }

    @Test
    void internalNotesAndTheirAttachmentsCannotBeReadOrReferencedByClient() {
        TicketView ticket = create(client, "LOANS");
        tickets.claim(ticket.id(), loansManager);
        MessageView root = tickets.clientThread(ticket.id(), client, 0, 20).getContent().getFirst();
        MessageView note = tickets.note(ticket.id(), loansManager, "Внутрішня перевірка ризиків");
        TicketView beforeUpload = tickets.getClient(ticket.id(), client);
        AttachmentView secret = attachments.uploadManager(ticket.id(), note.id(), loansManager,
                file("risks.txt", "Конфіденційна оцінка"));
        TicketView afterUpload = tickets.getClient(ticket.id(), client);
        assertTrue(afterUpload.version() > beforeUpload.version());
        assertTrue(afterUpload.updatedAt().isAfter(beforeUpload.updatedAt()),
                "Attachment uploads must be visible through updated ticket metadata");
        assertEquals(7, secret.id().version());
        assertTrue(note.internalNote());
        assertEquals(2, tickets.managerThread(ticket.id(), loansManager, 0, 20).getTotalElements());
        assertEquals(List.of(root.id()), tickets.clientThread(ticket.id(), client, 0, 20).getContent().stream()
                .map(MessageView::id).toList());

        assertDenied(() -> tickets.replyClient(ticket.id(), client, new ReplyRequest("Батьківська нотатка", note.id())));
        assertDenied(() -> tickets.replyManager(ticket.id(), loansManager,
                new ReplyRequest("Публічна відповідь на таємну нотатку", note.id())));
        assertDenied(() -> attachments.listClient(ticket.id(), note.id(), client));
        assertDenied(() -> attachments.downloadClient(ticket.id(), secret.id(), client));
        assertDenied(() -> attachments.uploadClient(ticket.id(), note.id(), client, file("client.txt", "Спроба")));
        assertArrayEquals("Конфіденційна оцінка".getBytes(StandardCharsets.UTF_8),
                attachments.downloadManager(ticket.id(), secret.id(), loansManager).content());

        AttachmentView publicFile = attachments.uploadClient(ticket.id(), root.id(), client,
                file("application.txt", "Дані заявки"));
        assertEquals(List.of(publicFile.id()), attachments.listManager(ticket.id(), root.id(), loansManager)
                .stream().map(AttachmentView::id).toList());
        assertEquals("application.txt", attachments.downloadClient(ticket.id(), publicFile.id(), client).fileName());
        assertArrayEquals("Дані заявки".getBytes(StandardCharsets.UTF_8),
                attachments.downloadManager(ticket.id(), publicFile.id(), loansManager).content());

        UUID sameGroupManager = manager(loansGroup, true, false, null);
        assertEquals(1, attachments.listManager(ticket.id(), root.id(), sameGroupManager).size());
        UUID unauthorizedManager = manager(topic(null).defaultGroupId(), true, false, null);
        assertStatus(HttpStatus.FORBIDDEN,
                () -> attachments.listManager(ticket.id(), root.id(), unauthorizedManager));
        assertStatus(HttpStatus.NOT_FOUND,
                () -> attachments.downloadClient(ticket.id(), publicFile.id(), stranger()));
    }

    @Test
    void parentAndAttachmentReferencesCannotCrossTicketBoundary() {
        TicketView first = create(client, "LOANS");
        TicketView second = create(client, "LOANS");
        MessageView firstRoot = tickets.clientThread(first.id(), client, 0, 20).getContent().getFirst();
        AttachmentView attachment = attachments.uploadClient(first.id(), firstRoot.id(), client,
                file("first.txt", "Перший тікет"));

        assertDenied(() -> tickets.replyClient(second.id(), client, new ReplyRequest("Інший тікет", firstRoot.id())));
        assertDenied(() -> attachments.listClient(second.id(), firstRoot.id(), client));
        assertDenied(() -> attachments.downloadClient(second.id(), attachment.id(), client));
        assertEquals(1, tickets.clientThread(second.id(), client, 0, 20).getTotalElements());
    }

    @ParameterizedTest
    @EnumSource(value = TicketStatus.class, names = {"RESOLVED", "CLOSED", "REJECTED"})
    void terminalStateBlocksFurtherProcessing(TicketStatus terminal) {
        TicketView ticket = create(client, "LOANS");
        tickets.claim(ticket.id(), loansManager);
        switch (terminal) {
            case RESOLVED -> tickets.resolve(ticket.id(), loansManager, "Умови надані");
            case CLOSED -> tickets.close(ticket.id(), client, null, "Скасування звернення");
            case REJECTED -> tickets.reject(ticket.id(), loansManager, "Дублікат");
            default -> throw new AssertionError("Unexpected test status");
        }
        if (terminal == TicketStatus.REJECTED) {
            TicketView rejected = tickets.getClient(ticket.id(), client);
            assertNotNull(rejected.readAt());
            assertNotNull(rejected.responseTimeMinutes());
            assertTrue(rejected.responseTimeMinutes() >= 0);
        }

        assertStatus(HttpStatus.CONFLICT,
                () -> tickets.replyClient(ticket.id(), client, new ReplyRequest("Після завершення", null)));
        assertStatus(HttpStatus.CONFLICT,
                () -> tickets.replyManager(ticket.id(), loansManager, new ReplyRequest("Після завершення", null)));
        assertStatus(HttpStatus.CONFLICT, () -> tickets.markRead(ticket.id(), loansManager));
        assertStatus(HttpStatus.CONFLICT, () -> tickets.claim(ticket.id(), loansManager));
        assertStatus(HttpStatus.CONFLICT, () -> tickets.resolve(ticket.id(), loansManager, "Повторне вирішення"));
        assertEquals(terminal, tickets.getClient(ticket.id(), client).status());
        assertEquals(terminal == TicketStatus.CLOSED ? 1 : 2,
                tickets.clientThread(ticket.id(), client, 0, 20).getTotalElements());
    }

    @Test
    void arbitraryAdminTopicUsesDefaultGroupAndSpecificTypeRouteOverridesIt() {
        TopicView customTopic = topic(null);
        UUID customManager = manager(customTopic.defaultGroupId(), true, false, null);
        TicketView routedByTopic = create(client, customTopic.code());
        assertEquals(customTopic.defaultGroupId(), routedByTopic.assignedGroupId());
        assertEquals(routedByTopic.id(), tickets.queue(customManager, 0, 20).getContent().getFirst().id());
        assertEquals(7, customTopic.id().version());

        administration.upsertRouting(new RoutingRequest(MessageType.CREDIT, customTopic.code(), loansGroup, true));
        TicketView explicitRoute = create(client, customTopic.code());
        assertEquals(loansGroup, explicitRoute.assignedGroupId());
        assertEquals(explicitRoute.id(), tickets.queue(loansManager, 0, 20).getContent().getFirst().id());
        assertEquals(customTopic.defaultGroupId(), tickets.getClient(routedByTopic.id(), client).assignedGroupId(),
                "Administrative changes must not move tickets that already exist");
    }

    @Test
    void searchFindsPublicRepliesButExcludesNotesOtherClientsAndWildcardMatches() {
        TicketView discussed = create(client, "LOANS");
        tickets.claim(discussed.id(), loansManager);
        tickets.replyManager(discussed.id(), loansManager,
                new ReplyRequest("Потрібен лізинг для обладнання. Комісія 2% за тарифом LOAN_RATE.", null));
        tickets.note(discussed.id(), loansManager, "Службова SECRET_RISK перевірка");
        TicketView awaiting = tickets.create(client, new CreateTicketRequest(MessageType.CREDIT, "LOANS",
                "Інше звернення", "Комісія 2X за тарифом LOANXRATE.", null));
        tickets.create(stranger(), new CreateTicketRequest(MessageType.CREDIT, "LOANS",
                "Чуже звернення", "Лізинг для іншого клієнта. Комісія 2% за тарифом LOAN_RATE.", null));

        assertEquals(List.of(discussed.id()), tickets.listClient(client, null, "ЛІЗИНГ", 0, 20)
                .getContent().stream().map(TicketView::id).toList());
        assertEquals(List.of(discussed.id()), tickets.listManager(loansManager, null, "лізинг", 0, 20)
                .getContent().stream().map(TicketView::id).toList());
        assertEquals(0, tickets.listClient(client, null, "SECRET_RISK", 0, 20).getTotalElements());
        assertEquals(0, tickets.listManager(loansManager, null, "SECRET_RISK", 0, 20).getTotalElements());
        for (String literal : List.of("2%", "LOAN_RATE", "%", "_")) {
            assertEquals(List.of(discussed.id()), tickets.listClient(client, null, literal, 0, 20)
                    .getContent().stream().map(TicketView::id).toList(),
                    "Search must treat % and _ as literal characters: " + literal);
        }
        assertEquals(List.of(awaiting.id()), tickets.listClient(client, TicketStatus.NEW, null, 0, 20)
                .getContent().stream().map(TicketView::id).toList());
        assertEquals(0, tickets.listClient(client, TicketStatus.NEW, "лізинг", 0, 20).getTotalElements());
        var firstPage = tickets.listClient(client, null, null, 0, 1);
        var secondPage = tickets.listClient(client, null, null, 1, 1);
        assertEquals(2, firstPage.getTotalElements());
        assertEquals(2, firstPage.getTotalPages());
        assertEquals(awaiting.id(), firstPage.getContent().getFirst().id());
        assertEquals(discussed.id(), secondPage.getContent().getFirst().id());
        assertTrue(secondPage.isLast());
    }

    @Test
    void inactiveManagersVacationAndInactiveGroupsPreventAdmission() {
        TopicView customTopic = topic(null);
        UUID inactive = manager(customTopic.defaultGroupId(), false, false, null);
        UUID vacation = manager(customTopic.defaultGroupId(), true, true, null);
        UUID available = manager(customTopic.defaultGroupId(), true, false, null);
        TicketView ticket = create(client, customTopic.code());

        assertStatus(HttpStatus.FORBIDDEN, () -> tickets.claim(ticket.id(), inactive));
        assertStatus(HttpStatus.CONFLICT, () -> tickets.claim(ticket.id(), vacation));
        GroupView group = group(customTopic.defaultGroupId());
        assertStatus(HttpStatus.CONFLICT,
                () -> administration.updateGroup(group.id(), groupRequest(group, false, group.maxQueueSize())));
        assertTrue(group(group.id()).active(), "A group with open tickets cannot be disabled");
        tickets.close(ticket.id(), client, null, "Скасовано");
        administration.updateGroup(group.id(), groupRequest(group, false, group.maxQueueSize()));
        assertDenied(() -> create(client, customTopic.code()));
        assertDenied(() -> tickets.claim(ticket.id(), available));
        assertEquals(TicketStatus.CLOSED, tickets.getClient(ticket.id(), client).status());
    }

    @Test
    void reassignmentRequiresAvailableTargetInSameGroupAndChangesAccess() {
        TopicView otherTopic = topic(null);
        UUID sameGroup = manager(loansGroup, true, false, null);
        UUID otherGroup = manager(otherTopic.defaultGroupId(), true, false, null);
        UUID inactive = manager(loansGroup, false, false, null);
        UUID vacation = manager(loansGroup, true, true, null);
        TicketView ticket = create(client, "LOANS");
        tickets.claim(ticket.id(), loansManager);

        assertDenied(() -> tickets.reassign(ticket.id(), loansManager, otherGroup));
        assertDenied(() -> tickets.reassign(ticket.id(), loansManager, inactive));
        assertDenied(() -> tickets.reassign(ticket.id(), loansManager, vacation));
        TicketView reassigned = tickets.reassign(ticket.id(), loansManager, sameGroup);
        assertEquals(sameGroup, reassigned.assignedManagerId());
        assertEquals(loansGroup, reassigned.assignedGroupId());
        assertEquals(1, reassigned.reassignCount());
        assertEquals(TicketStatus.ASSIGNED, reassigned.status());
        assertStatus(HttpStatus.FORBIDDEN,
                () -> tickets.replyManager(ticket.id(), loansManager, new ReplyRequest("Старий менеджер", null)));
        MessageView answer = tickets.replyManager(ticket.id(), sameGroup, new ReplyRequest("Новий менеджер", null));
        assertEquals(sameGroup, answer.authorId());
    }

    @Test
    void concurrentClaimsAssignExactlyOneManager() throws Exception {
        UUID secondManager = manager(loansGroup, true, false, null);
        TicketView ticket = create(client, "LOANS");
        List<Outcome<TicketView>> outcomes = race(
                () -> tickets.claim(ticket.id(), loansManager),
                () -> tickets.claim(ticket.id(), secondManager));

        assertOneAdmission(outcomes);
        TicketView winner = outcomes.stream().filter(Outcome::succeeded).findFirst().orElseThrow().value();
        TicketView persisted = tickets.getClient(ticket.id(), client);
        assertEquals(winner.assignedManagerId(), persisted.assignedManagerId());
        assertEquals(TicketStatus.ASSIGNED, persisted.status());
    }

    @Test
    void managerCapacityIsEnforcedDuringConcurrentClaimsAndReassignment() throws Exception {
        UUID limitedManager = manager(loansGroup, true, false, 1);
        TicketView first = create(client, "LOANS");
        TicketView second = create(client, "LOANS");
        List<Outcome<TicketView>> outcomes = race(
                () -> tickets.claim(first.id(), limitedManager),
                () -> tickets.claim(second.id(), limitedManager));

        assertOneAdmission(outcomes);
        assertEquals(1, ticketRepository.countByAssignedManagerIdAndStatusIn(limitedManager, TicketStatus.ACTIVE));
        TicketView unassigned = tickets.getClient(first.id(), client).assignedManagerId() == null ? first : second;
        tickets.claim(unassigned.id(), loansManager);
        assertStatus(HttpStatus.CONFLICT, () -> tickets.reassign(unassigned.id(), loansManager, limitedManager));
    }

    @Test
    void groupCapacityIsEnforcedDuringConcurrentCreationAndReleasedAfterClosure() throws Exception {
        TopicView limitedTopic = topic(1);
        List<Outcome<TicketView>> outcomes = race(
                () -> create(client, limitedTopic.code()),
                () -> create(stranger(), limitedTopic.code()));

        assertOneAdmission(outcomes);
        TicketView admitted = outcomes.stream().filter(Outcome::succeeded).findFirst().orElseThrow().value();
        assertEquals(1, ticketRepository.countByAssignedGroupIdAndStatusIn(limitedTopic.defaultGroupId(), TicketStatus.ACTIVE));
        tickets.close(admitted.id(), new ClientCaller(admitted.userId(), jdbc.queryForObject("SELECT client_id FROM ticket.tickets WHERE id = ?", UUID.class, admitted.id())), null, "Скасовано");
        TicketView next = create(client, limitedTopic.code());
        assertEquals(TicketStatus.NEW, next.status());
    }

    /** Someone from another company: they must never see this company's correspondence. */
    private static ClientCaller stranger() {
        return new ClientCaller(UUID.randomUUID(), UUID.randomUUID());
    }

    @Test
    void correspondenceBelongsToTheCompanyAndLegacyTicketsStayWithTheirAuthor() {
        TicketView ticket = create(client, "LOANS");
        var colleague = new ClientCaller(UUID.randomUUID(), client.companyId());
        assertEquals(List.of(ticket.id()), tickets.listClient(colleague, null, null, 0, 20).getContent().stream()
                .map(TicketView::id).toList());
        MessageView reply = tickets.replyClient(ticket.id(), colleague, new ReplyRequest("Доповнення колеги", null));
        assertEquals(colleague.userId(), reply.authorId());
        assertEquals(client.userId(), tickets.getClient(ticket.id(), colleague).userId());
        var outsider = stranger();
        assertStatus(HttpStatus.NOT_FOUND, () -> tickets.getClient(ticket.id(), outsider));
        assertEquals(0, tickets.listClient(outsider, null, null, 0, 20).getTotalElements());

        jdbc.update("UPDATE ticket.tickets SET client_id = NULL WHERE id = ?", ticket.id());
        assertEquals(ticket.id(), tickets.getClient(ticket.id(), client).id());
        assertStatus(HttpStatus.NOT_FOUND, () -> tickets.getClient(ticket.id(), colleague));
        assertEquals(0, tickets.listClient(colleague, null, null, 0, 20).getTotalElements());
    }

    private TicketView create(ClientCaller caller, String topic) {
        return tickets.create(caller, new CreateTicketRequest(MessageType.CREDIT, topic,
                "Умови кредитування", "Потрібна консультація щодо кредиту", null));
    }

    private UUID manager(UUID group, boolean active, boolean vacation, Integer capacity) {
        UUID id = UUID.randomUUID();
        administration.syncManager(id, new ManagerRequest(group, "Менеджер " + id,
                id + "@bank.test", active, vacation, capacity));
        return id;
    }

    private TopicView topic(Integer capacity) {
        String code = "TEST_" + UUID.randomUUID().toString().replace("-", "").toUpperCase();
        GroupView group = administration.createGroup(new GroupRequest(code, "Група " + code,
                "Тестова група", true, capacity, 120, 1440));
        return administration.createTopic(new TopicRequest(code, "Тема " + code,
                "Topic " + code, group.id(), true));
    }

    private GroupView group(UUID id) {
        return administration.groups().stream().filter(group -> group.id().equals(id)).findFirst().orElseThrow();
    }

    private GroupRequest groupRequest(GroupView group, boolean active, Integer capacity) {
        return new GroupRequest(group.code(), group.name(), group.description(), active, capacity,
                group.slaResponseMinutes(), group.slaResolutionMinutes());
    }

    private MockMultipartFile file(String name, String content) {
        return new MockMultipartFile("file", name, "text/plain", content.getBytes(StandardCharsets.UTF_8));
    }

    private static void assertStatus(HttpStatus status, Runnable operation) {
        assertEquals(status, assertThrows(TicketException.class, operation::run).status());
    }

    private static void assertDenied(Runnable operation) {
        TicketException exception = assertThrows(TicketException.class, operation::run);
        assertTrue(exception.status().is4xxClientError(), () -> "Expected rejected operation: " + exception.status());
    }

    private static <T> void assertOneAdmission(List<Outcome<T>> outcomes) {
        assertEquals(1, outcomes.stream().filter(Outcome::succeeded).count(), outcomes::toString);
        Throwable rejection = outcomes.stream().filter(outcome -> !outcome.succeeded())
                .findFirst().orElseThrow().failure();
        TicketException exception = assertInstanceOf(TicketException.class, rejection);
        assertEquals(HttpStatus.CONFLICT, exception.status());
    }

    private static <T> List<Outcome<T>> race(Callable<T> first, Callable<T> second) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2,
                Thread.ofPlatform().daemon().name("ticket-race-", 0).factory());
        try {
            var firstResult = executor.submit(() -> runAfterSignal(first, ready, start));
            var secondResult = executor.submit(() -> runAfterSignal(second, ready, start));
            assertTrue(ready.await(10, TimeUnit.SECONDS), "Workers did not become ready");
            start.countDown();
            return List.of(firstResult.get(20, TimeUnit.SECONDS), secondResult.get(20, TimeUnit.SECONDS));
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    private static <T> Outcome<T> runAfterSignal(Callable<T> operation, CountDownLatch ready, CountDownLatch start) {
        ready.countDown();
        try {
            if (!start.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Concurrent operation was never started");
            }
            return new Outcome<>(operation.call(), null);
        } catch (Exception failure) {
            return new Outcome<>(null, failure);
        }
    }

    private record Outcome<T>(T value, Throwable failure) {
        boolean succeeded() { return failure == null; }
    }
}
