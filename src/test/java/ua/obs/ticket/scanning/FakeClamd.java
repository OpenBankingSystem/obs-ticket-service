package ua.obs.ticket.scanning;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;

/** Speaks clamd's INSTREAM protocol. */
public final class FakeClamd implements AutoCloseable {
    /** The harmless file that every antivirus reports, split so that this source is not reported itself. */
    public static final String EICAR = "X5O!P%@AP[4\\PZX54(P^)7CC)7}$" + "EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*";
    private final ServerSocket server;
    /** Null closes the connection without an answer. */
    public volatile Function<byte[], String> answer;

    public FakeClamd() {
        try { server = new ServerSocket(0, 10, InetAddress.getLoopbackAddress()); } catch (IOException failure) { throw new IllegalStateException(failure); }
        reset();
        Thread.ofPlatform().daemon().start(() -> {
            while (!server.isClosed()) try (var socket = server.accept()) {
                var in = new DataInputStream(socket.getInputStream());
                if (!new String(in.readNBytes(10), StandardCharsets.US_ASCII).equals("zINSTREAM\0")) continue;
                var file = new ByteArrayOutputStream();
                for (int size = in.readInt(); size != 0; size = in.readInt()) file.write(in.readNBytes(size));
                var text = answer.apply(file.toByteArray());
                if (text != null) socket.getOutputStream().write((text + "\0").getBytes(StandardCharsets.UTF_8));
            } catch (IOException closed) { /* the next connection, or the end */ }
        });
    }
    public void reset() { answer = file -> new String(file, StandardCharsets.ISO_8859_1).contains(EICAR) ? "stream: Eicar-Test-Signature FOUND" : "stream: OK"; }
    public String address() { return server.getInetAddress().getHostAddress() + ":" + server.getLocalPort(); }
    @Override public void close() throws IOException { server.close(); }
}
