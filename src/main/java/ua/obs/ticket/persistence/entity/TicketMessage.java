package ua.obs.ticket.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;
import ua.obs.ticket.domain.AuthorType;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ticket_messages", schema = "ticket")
@Getter
@Setter
@NoArgsConstructor
public class TicketMessage {
    @Id
    @Generated(event = EventType.INSERT)
    @ColumnDefault("uuidv7()")
    private UUID id;

    @Column(name = "ticket_id", nullable = false, updatable = false)
    private UUID ticketId;

    @Column(name = "parent_message_id")
    private UUID parentMessageId;

    @Column(name = "author_id", nullable = false)
    private UUID authorId;

    @Enumerated(EnumType.STRING)
    @Column(name = "author_type", nullable = false, length = 20)
    private AuthorType authorType;

    @Column(nullable = false, length = 5000)
    private String content;

    @Column(name = "internal_note", nullable = false)
    private boolean internalNote;

    @Column(name = "idempotency_key", length = 100, updatable = false)
    private String idempotencyKey;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
