package ua.obs.ticket.application;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import ua.obs.ticket.domain.MessageType;
import ua.obs.ticket.scanning.FakeClamd;
import ua.obs.ticket.web.dto.CreateTicketRequest;

/** Audit and events must be delivered whatever the antivirus does. */
@SpringBootTest(properties = {"ticket.jwt.issuer=https://issuer.test", "ticket.jwt.jwk-set-uri=https://issuer.test/jwks", "ticket.jwt.audience=ticket-tests"})
class SchedulingIntegrationTest {
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18");
    private static final FakeClamd CLAMD = new FakeClamd();
    static final java.util.concurrent.atomic.AtomicInteger TICKS = new java.util.concurrent.atomic.AtomicInteger();
    static { POSTGRES.start(); }
    @org.springframework.boot.test.context.TestConfiguration static class Other {
        @org.springframework.context.annotation.Bean Object otherJob() { return new Job(); }
    }
    static class Job { @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 100) public void tick() { TICKS.incrementAndGet(); } }
    @DynamicPropertySource static void properties(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("ticket.scanner.address", CLAMD::address);
    }
    @Autowired private TicketService tickets;
    @Autowired private AttachmentService attachments;
    @Test void aHungAntivirusDoesNotStopOtherJobs() throws Exception {
        var hung = new java.util.concurrent.CountDownLatch(1);
        CLAMD.answer = file -> { hung.countDown(); try { Thread.sleep(5000); } catch (InterruptedException stop) { } return "stream: OK"; };
        var client = new ClientCaller(UUID.randomUUID(), UUID.randomUUID());
        var ticket = tickets.create(client, new CreateTicketRequest(MessageType.QUESTION, "LOANS", "a", "b", null)).id();
        var message = tickets.clientThread(ticket, client, 0, 1).getContent().getFirst().id();
        attachments.uploadClient(ticket, message, client, new MockMultipartFile("file", "f.txt", "text/plain", "x".getBytes(StandardCharsets.UTF_8)));
        assertTrue(hung.await(10, java.util.concurrent.TimeUnit.SECONDS));
        int before = TICKS.get(); Thread.sleep(2000);
        assertTrue(TICKS.get() - before > 10);
    }
}
