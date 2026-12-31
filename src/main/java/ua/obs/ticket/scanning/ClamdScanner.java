package ua.obs.ticket.scanning;

import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import ua.obs.ticket.application.VirusScanner;
import ua.obs.tls.DeploymentProfile;

/** ClamAV over its INSTREAM command. The protocol has no encryption, so clamd must run beside the service, on the loopback address. */
@Component
class ClamdScanner implements VirusScanner {
    private static final int CHUNK = 64 * 1024, MAX_ANSWER = 1024;
    private final InetSocketAddress address;
    private final int timeoutMs;

    ClamdScanner(@Value("${ticket.scanner.address:}") String address, @Value("${ticket.scanner.timeout:30s}") Duration timeout, Environment environment) throws IOException {
        boolean strict = DeploymentProfile.strict(environment);
        if (address.isBlank()) {
            if (strict) throw new IllegalStateException("TICKET_SCANNER_ADDRESS is required outside dev, test and local: attachments must be checked for malware");
            this.address = null;
        } else {
            int colon = address.lastIndexOf(':');
            if (colon < 1 || !address.substring(colon + 1).matches("[0-9]{1,5}")) throw new IllegalArgumentException("ticket.scanner.address must be host:port");
            var host = InetAddress.getByName(address.substring(0, colon));
            if (strict && !host.isLoopbackAddress()) throw new IllegalStateException("clamd has no encryption, so TICKET_SCANNER_ADDRESS must be a loopback address outside dev, test and local");
            this.address = new InetSocketAddress(host, Integer.parseInt(address.substring(colon + 1)));
        }
        // The claim of a file lasts two minutes.
        if (timeout.toMillis() < 1000 || timeout.toMillis() > 90_000) throw new IllegalArgumentException("ticket.scanner.timeout must be 1..90 seconds");
        timeoutMs = Math.toIntExact(timeout.toMillis());
    }
    @Override public boolean enabled() { return address != null; }

    @Override public String scan(byte[] content) throws IOException {
        try (var socket = new Socket()) {
            socket.connect(address, 5000);
            socket.setSoTimeout(timeoutMs);
            var out = new DataOutputStream(socket.getOutputStream());
            out.write("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
            for (int from = 0; from < content.length; from += CHUNK) {
                int size = Math.min(CHUNK, content.length - from);
                out.writeInt(size);
                out.write(content, from, size);
            }
            out.writeInt(0);
            out.flush();
            return verdict(new String(socket.getInputStream().readNBytes(MAX_ANSWER), StandardCharsets.UTF_8));
        }
    }
    /** Only the two documented answers count. Anything else, such as an exceeded size limit, proves nothing. */
    static String verdict(String answer) throws IOException {
        var text = answer.replace("\0", "").strip();
        if (text.equals("stream: OK")) return null;
        if (text.startsWith("stream: ") && text.endsWith(" FOUND") && text.length() > 14) {
            var name = text.substring(8, text.length() - 6).strip();
            if (!name.isEmpty()) return name.substring(0, Math.min(255, name.length()));
        }
        throw new IOException("The antivirus gave no verdict");
    }
}
