package ua.obs.ticket.scanning;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class ClamdScannerTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static MockEnvironment dev() { var environment = new MockEnvironment(); environment.setActiveProfiles("dev"); return environment; }

    @Test void sendsTheWholeFileAndTrustsOnlyClearAnswers() throws Exception {
        try (var clamd = new FakeClamd()) {
            var scanner = new ClamdScanner(clamd.address(), TIMEOUT, new MockEnvironment());
            var large = new byte[10 * 1024 * 1024];
            large[large.length - 1] = 7;
            clamd.answer = file -> Arrays.equals(file, large) ? "stream: OK" : "stream: Damaged FOUND";
            assertNull(scanner.scan(large));
            clamd.reset();
            assertEquals("Eicar-Test-Signature", scanner.scan(FakeClamd.EICAR.getBytes()));
            for (var answer : new String[] {"", "OK", "stream: OK later", "stream:  FOUND", "INSTREAM size limit exceeded. ERROR", "stream: Can't allocate memory ERROR"}) {
                clamd.answer = file -> answer;
                assertThrows(IOException.class, () -> scanner.scan(new byte[] {1}), answer);
            }
            clamd.answer = file -> null;
            assertThrows(IOException.class, () -> scanner.scan(new byte[] {1}));
        }
    }

    @Test void aDeploymentCannotStartWithoutALocalAntivirus() throws Exception {
        assertTrue(assertThrows(IllegalStateException.class, () -> new ClamdScanner("", TIMEOUT, new MockEnvironment())).getMessage().contains("TICKET_SCANNER_ADDRESS"));
        assertThrows(IllegalStateException.class, () -> new ClamdScanner("192.0.2.1:3310", TIMEOUT, new MockEnvironment()));
        assertThrows(IllegalArgumentException.class, () -> new ClamdScanner("localhost", TIMEOUT, new MockEnvironment()));
        assertFalse(new ClamdScanner("", TIMEOUT, dev()).enabled());
        assertTrue(new ClamdScanner("localhost:3310", TIMEOUT, new MockEnvironment()).enabled());
    }
}
