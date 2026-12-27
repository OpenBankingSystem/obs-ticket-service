package ua.obs.ticket.transport;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.google.protobuf.ByteString;
import io.grpc.Attributes;
import io.grpc.Grpc;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.util.List;
import java.util.UUID;
import javax.net.ssl.SSLSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.grpc.server.lifecycle.GrpcServerLifecycle;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import ua.obs.ticket.api.v1.*;
import ua.obs.ticket.application.AttachmentService;
import ua.obs.ticket.application.ClientCaller;
import ua.obs.ticket.application.TicketService;
import ua.obs.ticket.application.TicketView;
import ua.obs.ticket.domain.MessageType;
import ua.obs.ticket.realtime.RealtimeTestCertificates;
import ua.obs.ticket.web.dto.CreateTicketRequest;
import ua.obs.ticket.web.dto.ReplyRequest;

/** The backoffice contract over real mTLS and PostgreSQL. */
@SpringBootTest(properties = {
        "ticket.jwt.issuer=https://issuer.test", "ticket.jwt.jwk-set-uri=https://issuer.test/jwks", "ticket.jwt.audience=ticket-tests",
        "spring.grpc.server.enabled=true", "spring.grpc.server.port=0", "ticket.backoffice-callers=spiffe://obs/ticket-service"
})
class TicketBackofficeIntegrationTest {
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18");
    private static final RealtimeTestCertificates TLS;
    private static final RealtimeTestCertificates STRANGER;
    static {
        POSTGRES.start();
        try {
            TLS = new RealtimeTestCertificates(Files.createTempDirectory("ticket-tls"));
            STRANGER = new RealtimeTestCertificates(Files.createTempDirectory("ticket-tls"));
        } catch (Exception failure) { throw new ExceptionInInitializerError(failure); }
    }
    @DynamicPropertySource
    static void environment(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("TICKET_TLS_CERTIFICATE", TLS.serverCertificate::toString);
        properties.add("TICKET_TLS_PRIVATE_KEY", TLS.serverKey::toString);
        properties.add("TICKET_TLS_CA", TLS.ca::toString);
    }

    @Autowired private TicketService tickets;
    @Autowired private AttachmentService attachments;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private GrpcServerLifecycle server;
    private final Employee olena = employee("Олена Коваль");
    private final Employee petro = employee("Петро Мельник");
    private final ClientCaller client = new ClientCaller(UUID.randomUUID(), UUID.randomUUID());
    private ManagedChannel channel;
    private TicketBackofficeServiceGrpc.TicketBackofficeServiceBlockingStub api;

    @BeforeEach
    void connect() throws Exception {
        jdbc.execute("TRUNCATE TABLE ticket.tickets, ticket.managers CASCADE");
        channel = channel(TLS.clientCertificate, TLS.clientKey);
        api = TicketBackofficeServiceGrpc.newBlockingStub(channel);
    }
    @AfterEach void disconnect() { channel.shutdownNow(); }

    @Test
    void employeeTakesATicketOfAnyGroupAndTalksToTheCustomer() {
        TicketView loan = create("LOANS", "Потрібен кредит");
        TicketView card = create("CARDS", "Картка не працює");
        var queue = list(olena, TicketQueue.TICKET_QUEUE_UNASSIGNED);
        assertEquals(List.of(loan.id().toString(), card.id().toString()), queue.getTicketsList().stream().map(Ticket::getTicketId).toList());
        assertEquals(2, queue.getTotal());
        var first = queue.getTickets(0);
        assertEquals("Кредити", first.getTopicName());
        assertEquals(client.companyId().toString(), first.getClientId());
        assertTrue(first.getAwaitingReply());

        for (var ticket : List.of(loan, card)) {
            var claimed = claim(olena, ticket, false);
            assertEquals(TicketState.TICKET_STATE_ASSIGNED, claimed.getState());
            assertEquals("Олена Коваль", claimed.getAssignedEmployeeName());
            assertEquals(claimed.getVersion(), claim(olena, ticket, false).getVersion(), "a repeated claim changes nothing");
        }
        assertEquals(2, list(olena, TicketQueue.TICKET_QUEUE_MINE).getTotal());
        assertEquals(0, list(petro, TicketQueue.TICKET_QUEUE_MINE).getTotal());

        var reply = say(olena, card, "Перевіряємо картку", false, "k-1");
        say(olena, card, "Клієнт уже дзвонив", true, "k-2");
        var thread = thread(card);
        assertEquals(TicketState.TICKET_STATE_IN_PROGRESS, thread.getTicket().getState());
        assertFalse(thread.getTicket().getAwaitingReply());
        assertEquals(3, thread.getTotalMessages());
        assertTrue(thread.getMessages(0).getFromCustomer());
        assertFalse(thread.getMessages(0).hasAuthorName());
        assertEquals("Олена Коваль", thread.getMessages(1).getAuthorName());
        assertTrue(thread.getMessages(2).getInternalNote());
        assertEquals(List.of(reply.getContent()), tickets.clientThread(card.id(), client, 0, 20).stream()
                .filter(message -> message.authorType().name().equals("MANAGER")).map(message -> message.content()).toList(), "the customer sees no notes");

        tickets.replyClient(card.id(), client, new ReplyRequest("Дякую", null));
        assertTrue(thread(card).getTicket().getAwaitingReply());
        var finished = api.finishTicket(FinishTicketRequest.newBuilder().setEmployee(olena).setTicketId(card.id().toString()).setComment("Готово").build());
        assertEquals(TicketState.TICKET_STATE_RESOLVED, finished.getState());
        assertFalse(finished.getAwaitingReply());
        assertStatus(Status.Code.FAILED_PRECONDITION, () -> say(olena, card, "Ще одне", false, "k-3"));
    }

    @Test
    void onlyTheAssignedEmployeeWritesAndAColleagueMustTakeOver() {
        TicketView ticket = create("LOANS", "Питання");
        assertStatus(Status.Code.FAILED_PRECONDITION, () -> say(petro, ticket, "Вітаю", false, "k-1"));
        claim(olena, ticket, false);
        assertStatus(Status.Code.FAILED_PRECONDITION, () -> claim(petro, ticket, false));
        assertStatus(Status.Code.FAILED_PRECONDITION, () -> say(petro, ticket, "Вітаю", false, "k-1"));
        assertEquals("Петро Мельник", claim(petro, ticket, true).getAssignedEmployeeName());
        say(petro, ticket, "Вітаю", false, "k-1");
        assertStatus(Status.Code.FAILED_PRECONDITION, () -> say(olena, ticket, "Вітаю", false, "k-1"));
        assertEquals(1, jdbc.queryForObject("SELECT reassign_count FROM ticket.tickets", Integer.class));
        assertEquals(petro.getEmployeeId(), jdbc.queryForObject("SELECT payload::jsonb->'actor'->>'id' FROM ticket.audit_outbox WHERE payload::jsonb->>'action'='TICKET_REASSIGNED' AND payload::jsonb->'resource'->>'id'=?",
                String.class, ticket.id().toString()));
    }

    @Test
    void aRepeatedRequestKeepsOneMessageAndOneFile() {
        TicketView ticket = create("LOANS", "Документи");
        claim(olena, ticket, false);
        var message = say(olena, ticket, "Надсилаю договір", false, "same");
        assertEquals(message.getMessageId(), say(olena, ticket, "Надсилаю договір", false, "same").getMessageId());
        assertStatus(Status.Code.FAILED_PRECONDITION, () -> say(olena, ticket, "Інший текст", false, "same"));
        byte[] content = new byte[10 * 1024 * 1024];
        content[7] = 42;
        var upload = UploadAttachmentRequest.newBuilder().setEmployee(olena).setTicketId(ticket.id().toString()).setMessageId(message.getMessageId())
                .setFileName("договір.pdf").setContent(ByteString.copyFrom(content)).setIdempotencyKey("file-1").build();
        var file = api.uploadAttachment(upload);
        assertEquals(file, api.uploadAttachment(upload));
        assertEquals(List.of(file), thread(ticket).getMessages(1).getAttachmentsList());
        var fromCustomer = attachments.uploadClient(ticket.id(), tickets.clientThread(ticket.id(), client, 0, 1).getContent().getFirst().id(), client,
                new MockMultipartFile("file", "довідка.txt", "text/plain", new byte[] {1, 2, 3}));
        assertArrayEquals(new byte[] {1, 2, 3}, download(ticket, fromCustomer.id().toString()).getContent().toByteArray());
        assertArrayEquals(content, download(ticket, file.getAttachmentId()).getContent().toByteArray());
        assertStatus(Status.Code.NOT_FOUND, () -> download(create("LOANS", "Інше"), file.getAttachmentId()));
    }

    @Test
    void filtersAndMalformedRequests() {
        TicketView ticket = create("LOANS", "Кредитна лінія 100%");
        create("CARDS", "Картка");
        var filter = ListTicketsRequest.newBuilder().setEmployee(olena).setQueue(TicketQueue.TICKET_QUEUE_ALL).setSize(1);
        assertEquals(2, api.listTickets(filter.build()).getTotal());
        assertEquals(ticket.id().toString(), api.listTickets(filter.clone().setQuery("100%").build()).getTickets(0).getTicketId());
        assertEquals(0, api.listTickets(filter.clone().setState(TicketState.TICKET_STATE_CLOSED).build()).getTotal());
        assertEquals(0, api.listTickets(filter.clone().setClientId(UUID.randomUUID().toString()).build()).getTotal());
        assertStatus(Status.Code.INVALID_ARGUMENT, () -> api.listTickets(filter.clone().setSize(0).build()));
        assertStatus(Status.Code.INVALID_ARGUMENT, () -> api.listTickets(filter.clone().clearQueue().build()));
        assertStatus(Status.Code.INVALID_ARGUMENT, () -> api.listTickets(filter.clone().clearEmployee().build()));
        claim(olena, ticket, false);
        assertStatus(Status.Code.INVALID_ARGUMENT, () -> say(olena, ticket, " ", false, "k"));
        assertStatus(Status.Code.INVALID_ARGUMENT, () -> say(olena, ticket, "Текст", false, ""));
    }

    @Test
    void untrustedWorkloadIsRejected() throws Exception {
        var foreign = channel(STRANGER.clientCertificate, STRANGER.clientKey);
        try {
            assertThrows(StatusRuntimeException.class, () -> TicketBackofficeServiceGrpc.newBlockingStub(foreign)
                    .listTickets(ListTicketsRequest.newBuilder().setEmployee(olena).setQueue(TicketQueue.TICKET_QUEUE_ALL).setSize(1).build()));
        } finally { foreign.shutdownNow(); }
        assertEquals(Status.Code.OK, admission("spiffe://obs/ticket-service"));
        assertEquals(Status.Code.PERMISSION_DENIED, admission("spiffe://obs/backoffice"));
        assertThrows(IllegalArgumentException.class, () -> new BackofficeCallerGuard(java.util.Set.of("https://obs/backoffice")));
    }

    /** The certificate of the test client is valid; only the allowlist differs. */
    @SuppressWarnings("unchecked")
    private static Status.Code admission(String allowed) throws Exception {
        SSLSession session = mock(SSLSession.class);
        try (var pem = Files.newInputStream(TLS.clientCertificate)) {
            when(session.getPeerCertificates()).thenReturn(new Certificate[] {CertificateFactory.getInstance("X.509").generateCertificate(pem)});
        }
        ServerCall<ListTicketsRequest, ListTicketsResponse> call = mock(ServerCall.class);
        when(call.getAttributes()).thenReturn(Attributes.newBuilder().set(Grpc.TRANSPORT_ATTR_SSL_SESSION, session).build());
        when(call.getMethodDescriptor()).thenReturn(TicketBackofficeServiceGrpc.getListTicketsMethod());
        ServerCallHandler<ListTicketsRequest, ListTicketsResponse> next = mock(ServerCallHandler.class);
        new BackofficeCallerGuard(java.util.Set.of(allowed)).interceptCall(call, new Metadata(), next);
        if (!mockingDetails(next).getInvocations().isEmpty()) return Status.Code.OK;
        var status = org.mockito.ArgumentCaptor.forClass(Status.class);
        verify(call).close(status.capture(), any());
        return status.getValue().getCode();
    }

    private TicketView create(String topic, String title) {
        return tickets.create(client, new CreateTicketRequest(MessageType.QUESTION, topic, title, "Добрий день", null));
    }
    private ListTicketsResponse list(Employee employee, TicketQueue queue) {
        return api.listTickets(ListTicketsRequest.newBuilder().setEmployee(employee).setQueue(queue).setSize(20).build());
    }
    private TicketThread thread(TicketView ticket) {
        return api.readThread(ReadThreadRequest.newBuilder().setEmployee(petro).setTicketId(ticket.id().toString()).setSize(50).build());
    }
    private Ticket claim(Employee employee, TicketView ticket, boolean takeOver) {
        return api.claimTicket(ClaimTicketRequest.newBuilder().setEmployee(employee).setTicketId(ticket.id().toString()).setTakeOver(takeOver).build());
    }
    private TicketMessage say(Employee employee, TicketView ticket, String text, boolean note, String key) {
        return api.addMessage(AddMessageRequest.newBuilder().setEmployee(employee).setTicketId(ticket.id().toString()).setContent(text).setInternalNote(note).setIdempotencyKey(key).build());
    }
    private AttachmentFile download(TicketView ticket, String attachment) {
        return api.withMaxInboundMessageSize(11 * 1024 * 1024).downloadAttachment(DownloadAttachmentRequest.newBuilder().setEmployee(petro).setTicketId(ticket.id().toString()).setAttachmentId(attachment).build());
    }
    private ManagedChannel channel(Path certificate, Path key) throws Exception {
        return NettyChannelBuilder.forAddress("localhost", server.getPort()).sslContext(GrpcSslContexts.forClient().trustManager(TLS.ca.toFile())
                .keyManager(certificate.toFile(), key.toFile()).build()).build();
    }
    private static Employee employee(String name) {
        return Employee.newBuilder().setEmployeeId(UUID.randomUUID().toString()).setName(name).setEmail("employee@bank.example").build();
    }
    private static void assertStatus(Status.Code code, Executable call) {
        assertEquals(code, assertThrows(StatusRuntimeException.class, call).getStatus().getCode());
    }
}
