package ua.obs.ticket.application;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import ua.obs.ticket.domain.AttachmentStatus;
import ua.obs.ticket.domain.MessageType;
import ua.obs.ticket.domain.TicketException;
import ua.obs.ticket.scanning.FakeClamd;
import ua.obs.ticket.web.dto.CreateTicketRequest;

/** Files stay in quarantine until the antivirus passes them, for the client and for the bank alike. */
@SpringBootTest(properties = {"ticket.jwt.issuer=https://issuer.test", "ticket.jwt.jwk-set-uri=https://issuer.test/jwks", "ticket.jwt.audience=ticket-tests", "ticket.scanner.job=false"})
class AttachmentScanningIntegrationTest {
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18");
    private static final FakeClamd CLAMD = new FakeClamd();
    static { POSTGRES.start(); }

    @DynamicPropertySource static void properties(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("ticket.scanner.address", CLAMD::address);
    }

    @Autowired private TicketService tickets;
    @Autowired private AttachmentService attachments;
    @Autowired private BackofficeTickets backoffice;
    @Autowired private AttachmentScanning scanning;
    @Autowired private JdbcTemplate jdbc;
    private final ClientCaller client = new ClientCaller(UUID.randomUUID(), UUID.randomUUID());
    private UUID ticket, message;

    @BeforeEach void start() {
        jdbc.execute("TRUNCATE TABLE ticket.tickets, ticket.managers CASCADE");
        CLAMD.reset();
        ticket = tickets.create(client, new CreateTicketRequest(MessageType.QUESTION, "LOANS", "Звернення", "Опис", null)).id();
        message = tickets.clientThread(ticket, client, 0, 1).getContent().getFirst().id();
    }

    @Test void malwareIsNeverGivenOut() {
        var file = upload(FakeClamd.EICAR);
        assertEquals(AttachmentStatus.CHECKING, file.status());
        refused("ATTACHMENT_BEING_CHECKED", file.id());
        assertTrue(scanning.scanNext());
        assertEquals(AttachmentStatus.BLOCKED, attachments.listClient(ticket, message, client).getFirst().status());
        assertEquals(AttachmentStatus.BLOCKED, backoffice.message(ticket, message).attachments().getFirst().status());
        refused("ATTACHMENT_BLOCKED", file.id());
        assertFalse(scanning.scanNext());
        assertEquals("Eicar-Test-Signature", jdbc.queryForObject("SELECT scan_finding FROM ticket.ticket_attachments", String.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM ticket.audit_outbox WHERE payload LIKE '%TICKET_ATTACHMENT_BLOCKED%' AND payload LIKE '%" + file.id() + "%'", Integer.class));
    }

    @Test void aCleanFileBecomesAvailableAndScreensAreTold() {
        var file = upload("Договір");
        long before = tickets.getClient(ticket, client).version();
        assertTrue(scanning.scanNext());
        assertTrue(tickets.getClient(ticket, client).version() > before);
        assertEquals("Договір", new String(attachments.downloadClient(ticket, file.id(), client).content(), StandardCharsets.UTF_8));
        assertEquals("Договір", new String(backoffice.download(ticket, file.id()).content(), StandardCharsets.UTF_8));
    }

    @Test void filesWaitWhileTheAntivirusIsDown() {
        var file = upload("Договір");
        CLAMD.answer = content -> null;
        assertTrue(scanning.scanNext());
        assertFalse(scanning.scanNext(), "waits before the next attempt");
        refused("ATTACHMENT_BEING_CHECKED", file.id());
        CLAMD.reset();
        jdbc.update("UPDATE ticket.ticket_attachments SET scan_at = now() - interval '1 minute'");
        assertTrue(scanning.scanNext());
        assertEquals(AttachmentStatus.AVAILABLE, attachments.listClient(ticket, message, client).getFirst().status());
    }

    @Test void filesFromBeforeTheUpgradeAreCheckedToo() {
        jdbc.execute("DROP DATABASE IF EXISTS upgrade");
        jdbc.execute("CREATE DATABASE upgrade");
        var url = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/upgrade");
        var flyway = Flyway.configure().dataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword()).schemas("ticket").defaultSchema("ticket");
        flyway.target("6").load().migrate();
        var old = new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword()));
        old.execute("ALTER TABLE ticket.ticket_attachments DROP CONSTRAINT fk_ticket_attachments_message, DROP CONSTRAINT ticket_attachments_ticket_id_fkey");
        old.update("INSERT INTO ticket.ticket_attachments (ticket_id, message_id, uploader_id, file_name, content_type, size_bytes, content, created_at) VALUES (uuidv7(), uuidv7(), uuidv7(), 'a', 'b', 1, 'x', now())");
        flyway.target("latest").load().migrate();
        assertEquals("PENDING", old.queryForObject("SELECT scan_state FROM ticket.ticket_attachments WHERE scan_at <= now()", String.class));
    }

    @Test void newFilesDoNotWaitForTheOldOnes() {
        for (int i = 0; i < 5; i++) upload("old " + i);
        jdbc.update("UPDATE ticket.ticket_attachments SET scan_at = now() - interval '1 second', created_at = now() - interval '1 year'");
        var fresh = upload("new");
        assertTrue(scanning.scanNext());
        assertEquals("CLEAN", jdbc.queryForObject("SELECT scan_state FROM ticket.ticket_attachments WHERE id = ?", String.class, fresh.id()));
        for (int i = 0; i < 5; i++) assertTrue(scanning.scanNext());
        assertFalse(scanning.scanNext());
    }

    private AttachmentView upload(String content) {
        return attachments.uploadClient(ticket, message, client, new MockMultipartFile("file", "file.txt", "text/plain", content.getBytes(StandardCharsets.UTF_8)));
    }
    private void refused(String code, UUID file) {
        for (Executable download : new Executable[] {() -> attachments.downloadClient(ticket, file, client), () -> backoffice.download(ticket, file)})
            assertEquals(code, assertThrows(TicketException.class, download).code());
    }
}
