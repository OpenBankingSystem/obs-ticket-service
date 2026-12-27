package ua.obs.ticket.application;

import java.util.UUID;
import ua.obs.ticket.persistence.entity.TicketGroup;

public record GroupView(UUID id, String code, String name, String description, boolean active,
                        Integer maxQueueSize, int slaResponseMinutes, int slaResolutionMinutes) {
    public static GroupView from(TicketGroup group) {
        return new GroupView(group.getId(), group.getCode(), group.getName(), group.getDescription(),
                group.isActive(), group.getMaxQueueSize(), group.getSlaResponseMinutes(), group.getSlaResolutionMinutes());
    }
}
