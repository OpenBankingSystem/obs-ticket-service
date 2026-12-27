package ua.obs.ticket.application;

import java.util.UUID;
import ua.obs.ticket.persistence.entity.TicketTopic;

public record TopicView(UUID id, String code, String nameUk, String nameEn, UUID defaultGroupId, boolean active) {
    public static TopicView from(TicketTopic topic) {
        return new TopicView(topic.getId(), topic.getCode(), topic.getNameUk(), topic.getNameEn(),
                topic.getDefaultGroupId(), topic.isActive());
    }
}
