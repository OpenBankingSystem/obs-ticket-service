package ua.obs.ticket.application;

import java.time.Instant;
import java.util.UUID;
import ua.obs.ticket.domain.AttachmentStatus;
import ua.obs.ticket.persistence.entity.TicketAttachment;
import ua.obs.ticket.persistence.repository.AttachmentMetadata;

public record AttachmentView(UUID id, UUID ticketId, UUID messageId, UUID uploaderId, String fileName,
                             String contentType, long sizeBytes, Instant createdAt, AttachmentStatus status) {
    public static AttachmentView from(AttachmentMetadata attachment, AttachmentScanning scanning) {
        return new AttachmentView(attachment.getId(), attachment.getTicketId(), attachment.getMessageId(),
                attachment.getUploaderId(), attachment.getFileName(), attachment.getContentType(),
                attachment.getSizeBytes(), attachment.getCreatedAt(),
                scanning.status(attachment.getScanState()));
    }
    public static AttachmentView from(TicketAttachment attachment, AttachmentScanning scanning) {
        return new AttachmentView(attachment.getId(), attachment.getTicketId(), attachment.getMessageId(),
                attachment.getUploaderId(), attachment.getFileName(), attachment.getContentType(),
                attachment.getSizeBytes(), attachment.getCreatedAt(),
                scanning.status(attachment.getScanState()));
    }
}
