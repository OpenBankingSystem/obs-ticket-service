package ua.obs.ticket.application;

import java.io.IOException;

public interface VirusScanner {
    /** Off only in development: files are then given out unchecked. */
    boolean enabled();
    /** Null for a clean file, otherwise the name of what was found. An exception means that nothing is known. */
    String scan(byte[] content) throws IOException;
}
