package ua.obs.ticket.application;

import java.time.Instant;
import java.util.UUID;
import ua.obs.ticket.domain.AuthorType;
import ua.obs.ticket.persistence.entity.TicketMessage;

public record MessageView(UUID id, UUID ticketId, UUID parentMessageId, UUID authorId,
                          AuthorType authorType, String content, boolean internalNote, Instant createdAt) {
    public static MessageView from(TicketMessage message) {
        return new MessageView(message.getId(), message.getTicketId(), message.getParentMessageId(),
                message.getAuthorId(), message.getAuthorType(), message.getContent(),
                message.isInternalNote(), message.getCreatedAt());
    }
}
