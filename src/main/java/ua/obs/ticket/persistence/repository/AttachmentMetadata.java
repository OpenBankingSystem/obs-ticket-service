package ua.obs.ticket.persistence.repository;

import java.time.Instant;
import java.util.UUID;
import ua.obs.ticket.domain.ScanState;

public interface AttachmentMetadata {
    UUID getId();
    UUID getTicketId();
    UUID getMessageId();
    UUID getUploaderId();
    String getFileName();
    String getContentType();
    long getSizeBytes();
    Instant getCreatedAt();
    ScanState getScanState();
}
