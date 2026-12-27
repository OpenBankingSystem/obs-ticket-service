package ua.obs.ticket.persistence.repository;

import java.time.Instant;
import java.util.UUID;

public interface AttachmentMetadata {
    UUID getId();
    UUID getTicketId();
    UUID getMessageId();
    UUID getUploaderId();
    String getFileName();
    String getContentType();
    long getSizeBytes();
    Instant getCreatedAt();
}
