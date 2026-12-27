package ua.obs.ticket.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;
import ua.obs.ticket.domain.MessageType;
import ua.obs.ticket.domain.Priority;
import ua.obs.ticket.domain.TicketStatus;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "tickets", schema = "ticket")
@Getter
@Setter
@NoArgsConstructor
public class Ticket {
    @Id
    @Generated(event = EventType.INSERT)
    @ColumnDefault("uuidv7()")
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    /** The company that owns the correspondence; null only for tickets from before company ownership. */
    @Column(name = "client_id")
    private UUID clientId;

    @Enumerated(EnumType.STRING)
    @Column(name = "message_type", nullable = false, length = 50)
    private MessageType messageType;

    @Column(name = "topic_code", nullable = false, length = 100)
    private String topicCode;

    @Column(nullable = false, length = 255)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Priority priority = Priority.NORMAL;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TicketStatus status = TicketStatus.NEW;

    @Column(name = "assigned_group_id", nullable = false)
    private UUID assignedGroupId;

    @Column(name = "assigned_manager_id")
    private UUID assignedManagerId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "assigned_at")
    private Instant assignedAt;

    @Column(name = "read_at")
    private Instant readAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "resolution_comment", length = 5000)
    private String resolutionComment;

    @Column(name = "satisfaction_rating")
    private Integer satisfactionRating;

    @Column(name = "user_feedback", length = 2000)
    private String userFeedback;

    @Column(name = "reassign_count", nullable = false)
    private int reassignCount;

    @Column(name = "response_time_minutes")
    private Integer responseTimeMinutes;

    @Version
    @Column(nullable = false)
    private long version;
}
