package ua.obs.ticket.application;

import java.time.Instant;
import java.util.UUID;
import ua.obs.ticket.domain.*;
import ua.obs.ticket.persistence.entity.Ticket;

public record TicketView(UUID id, UUID userId, MessageType type, String topic, String title,
                         Priority priority, TicketStatus status, UUID assignedGroupId, UUID assignedManagerId,
                         Instant createdAt, Instant updatedAt, Instant assignedAt, Instant readAt,
                         Instant resolvedAt, Instant closedAt, String resolutionComment,
                         Integer satisfactionRating, String userFeedback, int reassignCount,
                         Integer responseTimeMinutes, long version) {
    public static TicketView from(Ticket ticket) {
        return new TicketView(ticket.getId(), ticket.getUserId(), ticket.getMessageType(), ticket.getTopicCode(),
                ticket.getTitle(), ticket.getPriority(), ticket.getStatus(), ticket.getAssignedGroupId(),
                ticket.getAssignedManagerId(), ticket.getCreatedAt(), ticket.getUpdatedAt(), ticket.getAssignedAt(),
                ticket.getReadAt(), ticket.getResolvedAt(), ticket.getClosedAt(), ticket.getResolutionComment(),
                ticket.getSatisfactionRating(), ticket.getUserFeedback(), ticket.getReassignCount(),
                ticket.getResponseTimeMinutes(), ticket.getVersion());
    }
}
