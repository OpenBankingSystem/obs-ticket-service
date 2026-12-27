package ua.obs.ticket.application;

import java.util.UUID;
import ua.obs.ticket.domain.MessageType;
import ua.obs.ticket.persistence.entity.TicketRouting;

public record RoutingView(UUID id, MessageType type, String topic, UUID groupId, boolean active) {
    public static RoutingView from(TicketRouting routing) {
        return new RoutingView(routing.getId(), routing.getMessageType(), routing.getTopicCode(),
                routing.getGroupId(), routing.isActive());
    }
}
