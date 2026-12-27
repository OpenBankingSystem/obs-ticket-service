package ua.obs.ticket.realtime;

import io.grpc.Grpc;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import io.grpc.netty.shaded.io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.netty.shaded.io.netty.handler.ssl.ClientAuth;
import io.grpc.stub.StreamObserver;
import java.nio.file.Path;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import ua.obs.realtime.api.v1.EventIngressServiceGrpc;
import ua.obs.realtime.api.v1.PublishEventRequest;
import ua.obs.realtime.api.v1.PublishEventResponse;
import ua.obs.realtime.api.v1.RecipientRealm;
import ua.obs.ticket.application.AttachmentService;
import ua.obs.ticket.application.TicketAdministration;
import ua.obs.ticket.application.TicketService;
import ua.obs.ticket.application.TicketView;
import ua.obs.ticket.domain.MessageType;
import ua.obs.ticket.web.dto.CreateTicketRequest;
import ua.obs.ticket.web.dto.ManagerRequest;
import ua.obs.ticket.web.dto.ReplyRequest;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "ticket.jwt.issuer=https://issuer.test", "ticket.jwt.jwk-set-uri=https://issuer.test/jwks",
        "ticket.jwt.audience=ticket-tests", "ticket.realtime.enabled=false"
})
class TicketOutboxIntegrationTest {
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18");
    static { POSTGRES.start(); }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private TicketService tickets;
    @Autowired private TicketAdministration administration;
    @Autowired private AttachmentService attachments;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TicketEventRows outbox;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private Clock clock;
    @TempDir private Path certificateDirectory;
    private UUID owner;
    private UUID group;
    private UUID manager;
    private UUID colleague;

    @BeforeEach
    void prepare() {
        jdbc.execute("truncate ticket.tickets, ticket.managers cascade");
        owner = UUID.randomUUID();
        group = administration.topics(null).stream().filter(topic -> topic.code().equals("LOANS"))
                .findFirst().orElseThrow().defaultGroupId();
        manager = manager(group, true);
        colleague = manager(group, true);
    }

    @Test
    void domainAndOutboxCommitOrRollbackTogetherEvenWhenPublisherDisabled() {
        var transaction = new TransactionTemplate(transactions);
        assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(status -> {
            create(owner);
            assertEquals(1, count("ticket.event_outbox"));
            throw new IllegalStateException("Simulate rollback after source mutation");
        }));
        assertEquals(0, count("ticket.tickets"));
        assertEquals(0, count("ticket.ticket_messages"));
        assertEquals(0, count("ticket.event_outbox"));
        TicketView ticket = create(owner);
        PublishEventRequest event = envelopes(ticket.id()).getFirst();
        assertEquals("ticket.created", event.getEventType());
        assertEquals("ticket", event.getResourceType());
        assertEquals(ticket.id().toString(), event.getResourceRef());
        assertEquals(ticket.version(), event.getResourceVersion());
        assertEquals(7, UUID.fromString(event.getEventId()).version());
        assertEquals(1, count("ticket.event_outbox"));
        assertEquals(0, sent());
    }

    @Test
    void recipientSnapshotContainsOnlyOwnerAndCurrentActiveGroupWithBankOnlyNotes() {
        UUID inactive = manager(group, false);
        UUID otherGroup = administration.groups().stream().filter(candidate -> !candidate.id().equals(group))
                .findFirst().orElseThrow().id();
        UUID outsider = manager(otherGroup, true);
        TicketView ticket = create(owner);
        PublishEventRequest created = envelopes(ticket.id()).getFirst();
        assertEquals(Set.of(owner, manager, colleague), users(created));
        assertEquals(1, created.getRecipientsList().stream().filter(recipient -> recipient.getRealm() == RecipientRealm.CLIENT).count());
        assertFalse(users(created).contains(inactive));
        assertFalse(users(created).contains(outsider));
        assertTrue(created.getRecipientsList().stream().noneMatch(recipient -> recipient.hasProfileId()));

        tickets.claim(ticket.id(), manager);
        tickets.replyClient(ticket.id(), caller(owner), new ReplyRequest("Client confidential message", null));
        var note = tickets.note(ticket.id(), manager, "INTERNAL_SECRET_RISK");
        attachments.uploadManager(ticket.id(), note.id(), manager,
                new MockMultipartFile("file", "secret.txt", "text/plain", "INTERNAL_ATTACHMENT_BYTES".getBytes()));
        var events = envelopes(ticket.id());
        assertEquals(List.of("ticket.created", "ticket.assigned", "ticket.message.created", "ticket.note.created", "ticket.attachment.created"),
                events.stream().map(PublishEventRequest::getEventType).toList());
        for (PublishEventRequest event : events) {
            assertEquals(ticket.id().toString(), event.getResourceRef());
            assertFalse(event.toString().contains("SECRET_RISK"));
            assertFalse(event.toString().contains("ATTACHMENT_BYTES"));
            assertFalse(event.toString().contains("confidential message"));
        }
        for (PublishEventRequest event : events.subList(3, 5)) {
            assertEquals(Set.of(manager, colleague), users(event));
            assertTrue(event.getRecipientsList().stream().allMatch(recipient -> recipient.getRealm() == RecipientRealm.BANK));
        }
        assertEquals(tickets.getClient(ticket.id(), caller(owner)).version(), events.getLast().getResourceVersion());
        assertEquals(manager, jdbc.queryForObject("""
                select assigned_manager_id from ticket.event_outbox where event_type = 'ticket.attachment.created'
                """, UUID.class));
    }

    @Test
    void oversizedGroupSnapshotIsSplitWithinIngressRecipientLimit() {
        jdbc.update("""
                insert into ticket.managers (id, group_id, name, email, active, on_vacation)
                select uuidv7(), ?, 'Manager', 'bulk-' || entry || '@bank.test', true, false
                  from generate_series(1, 1000) entry
                """, group);
        TicketView ticket = create(owner);
        var events = envelopes(ticket.id());
        assertEquals(2, events.size());
        assertTrue(events.stream().allMatch(event -> event.getRecipientsCount() <= 1000));
        assertEquals(1003, events.stream().mapToInt(PublishEventRequest::getRecipientsCount).sum());
        assertEquals(1003, events.stream().flatMap(event -> event.getRecipientsList().stream())
                .map(recipient -> recipient.getRealm().name() + ":" + recipient.getUserId()).distinct().count());
        assertEquals(1, events.stream().flatMap(event -> event.getRecipientsList().stream())
                .filter(recipient -> recipient.getRealm() == RecipientRealm.CLIENT).count());
    }

    @Test
    void outagePersistsRetryAndDoesNotPublishNewerTicketVersionBeforeOlderReference() {
        TicketView first = create(owner);
        tickets.replyClient(first.id(), caller(owner), new ReplyRequest("Next ticket version", null));
        TicketView independent = create(UUID.randomUUID());
        List<PublishEventRequest> delivered = new CopyOnWriteArrayList<>();
        var worker = worker(event -> {
            if (event.getResourceRef().equals(first.id().toString())) {
                throw Status.UNAVAILABLE.withDescription("Bearer DO_NOT_PERSIST_TOKEN").asRuntimeException();
            }
            delivered.add(event);
        });
        assertEquals(2, worker.drainBatch(), "Blocked newer version must not be published");
        assertEquals(List.of(independent.id().toString()), delivered.stream().map(PublishEventRequest::getResourceRef).toList());
        assertEquals(1, sent());
        assertEquals(List.of(1, 0), jdbc.queryForList("""
                select attempts from ticket.event_outbox where ticket_id = ? order by resource_version, event_id
                """, Integer.class, first.id()));
        assertEquals("GRPC_UNAVAILABLE", jdbc.queryForObject("select last_error from ticket.event_outbox where attempts = 1", String.class));
        assertEquals(0, worker.drainBatch(), "Retry backoff must survive worker calls");

        jdbc.update("update ticket.event_outbox set next_attempt_at = now() - interval '1 second' where sent_at is null");
        List<PublishEventRequest> recovered = new CopyOnWriteArrayList<>();
        assertEquals(2, worker(recovered::add).drainBatch());
        assertEquals(List.of(0L, 1L), recovered.stream().map(PublishEventRequest::getResourceVersion).toList());
        assertEquals(3, sent());
    }

    @Test
    void mtlsPublisherRetriesIdenticalLostAcknowledgementAndAcceptsDuplicateResponse() throws Exception {
        var certificates = new RealtimeTestCertificates(certificateDirectory);
        var tls = GrpcSslContexts.forServer(certificates.serverCertificate.toFile(), certificates.serverKey.toFile())
                .trustManager(certificates.ca.toFile()).clientAuth(ClientAuth.REQUIRE).build();
        var requests = new CopyOnWriteArrayList<PublishEventRequest>();
        Set<String> accepted = ConcurrentHashMap.newKeySet();
        AtomicBoolean authenticatedCertificate = new AtomicBoolean();
        var ingress = new EventIngressServiceGrpc.EventIngressServiceImplBase() {
            @Override
            public void publishEvent(PublishEventRequest request, StreamObserver<PublishEventResponse> response) {
                requests.add(request);
                if (accepted.add(request.getEventId())) {
                    response.onError(Status.UNAVAILABLE.withDescription("Acknowledgement lost after durable acceptance").asRuntimeException());
                } else {
                    response.onNext(PublishEventResponse.newBuilder().setAccepted(false).setDeliveryCount(0).build());
                    response.onCompleted();
                }
            }
        };
        Server server = NettyServerBuilder.forPort(0).sslContext(tls).addService(ingress)
                .intercept(new ServerInterceptor() {
                    @Override
                    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(ServerCall<ReqT, RespT> call,
                                                                              Metadata headers, ServerCallHandler<ReqT, RespT> next) {
                        try {
                            var session = call.getAttributes().get(Grpc.TRANSPORT_ATTR_SSL_SESSION);
                            X509Certificate client = (X509Certificate) session.getPeerCertificates()[0];
                            authenticatedCertificate.set(client.getSubjectAlternativeNames().stream()
                                    .anyMatch(san -> san.get(0).equals(6) && san.get(1).equals("spiffe://obs/ticket-service")));
                        } catch (Exception failure) {
                            throw new AssertionError("Expected authenticated Ticket SPIFFE certificate", failure);
                        }
                        return next.startCall(call, headers);
                    }
                }).build().start();
        try (var publisher = new GrpcEventPublisher("localhost:" + server.getPort(),
                certificates.clientCertificate.toString(), certificates.clientKey.toString(), certificates.ca.toString())) {
            create(owner);
            var worker = worker(publisher);
            assertEquals(1, worker.drainBatch());
            assertEquals(0, sent());
            assertEquals(1, requests.size());
            jdbc.update("update ticket.event_outbox set next_attempt_at = now() - interval '1 second'");
            assertEquals(1, worker.drainBatch());
            assertEquals(1, sent());
            assertEquals(2, requests.size());
            assertEquals(requests.getFirst(), requests.getLast(), "Retry must preserve the original serialized event");
            assertTrue(authenticatedCertificate.get());
            assertNull(jdbc.queryForObject("select last_error from ticket.event_outbox", String.class));
        } finally {
            server.shutdownNow();
            server.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    private TicketOutboxWorker worker(EventPublisher publisher) {
        return new TicketOutboxWorker(outbox, transactions, publisher, clock);
    }

    private TicketView create(UUID user) {
        return tickets.create(caller(user), new CreateTicketRequest(MessageType.CREDIT, "LOANS", "Loan request",
                "Sensitive customer message", null));
    }

    private UUID manager(UUID groupId, boolean active) {
        UUID id = UUID.randomUUID();
        administration.syncManager(id, new ManagerRequest(groupId, "Manager", id + "@bank.test", active, false, null));
        return id;
    }

    private List<PublishEventRequest> envelopes(UUID ticket) {
        return jdbc.query("select envelope from ticket.event_outbox where ticket_id = ? order by resource_version, event_id",
                (row, index) -> {
                    try { return PublishEventRequest.parseFrom(row.getBytes("envelope")); }
                    catch (Exception failure) { throw new IllegalStateException(failure); }
                }, ticket);
    }

    private Set<UUID> users(PublishEventRequest request) {
        return request.getRecipientsList().stream().map(recipient -> UUID.fromString(recipient.getUserId()))
                .collect(java.util.stream.Collectors.toSet());
    }

    private long count(String table) { return jdbc.queryForObject("select count(*) from " + table, Long.class); }
    private long sent() { return jdbc.queryForObject("select count(*) from ticket.event_outbox where sent_at is not null", Long.class); }

    private static ua.obs.ticket.application.ClientCaller caller(java.util.UUID user) {
        return new ua.obs.ticket.application.ClientCaller(user, java.util.UUID.fromString("0f3c3a9e-5d55-4b1f-9a0e-2f7c1d2b3a4c"));
    }
}
