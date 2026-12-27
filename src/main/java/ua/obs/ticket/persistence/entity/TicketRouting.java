package ua.obs.ticket.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;
import ua.obs.ticket.domain.MessageType;

import java.util.UUID;

@Entity
@Table(name = "ticket_routings", schema = "ticket",
        uniqueConstraints = @UniqueConstraint(name = "uq_ticket_routings_type_topic", columnNames = {"message_type", "topic_code"}))
@Getter
@Setter
@NoArgsConstructor
public class TicketRouting {
    @Id
    @Generated(event = EventType.INSERT)
    @ColumnDefault("uuidv7()")
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(name = "message_type", nullable = false, length = 50)
    private MessageType messageType;

    @Column(name = "topic_code", nullable = false, length = 100)
    private String topicCode;

    @Column(name = "group_id", nullable = false)
    private UUID groupId;

    @Column(nullable = false)
    private boolean active = true;
}
