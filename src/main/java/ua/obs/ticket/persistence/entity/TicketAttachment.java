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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.generator.EventType;
import org.hibernate.type.SqlTypes;
import ua.obs.ticket.domain.ScanState;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ticket_attachments", schema = "ticket")
@Getter
@Setter
@NoArgsConstructor
public class TicketAttachment {
    @Id
    @Generated(event = EventType.INSERT)
    @ColumnDefault("uuidv7()")
    private UUID id;

    @Column(name = "ticket_id", nullable = false, updatable = false)
    private UUID ticketId;

    @Column(name = "message_id", nullable = false, updatable = false)
    private UUID messageId;

    @Column(name = "uploader_id", nullable = false)
    private UUID uploaderId;

    @Column(name = "file_name", nullable = false, length = 255)
    private String fileName;

    @Column(name = "content_type", nullable = false, length = 100)
    private String contentType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @JdbcTypeCode(SqlTypes.VARBINARY)
    @Column(nullable = false, columnDefinition = "bytea")
    private byte[] content;

    @Column(name = "idempotency_key", length = 100, updatable = false)
    private String idempotencyKey;

    /** Changed only by the scanning job, which updates the row directly. */
    @Enumerated(EnumType.STRING)
    @Column(name = "scan_state", nullable = false, updatable = false, length = 16)
    private ScanState scanState = ScanState.PENDING;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
