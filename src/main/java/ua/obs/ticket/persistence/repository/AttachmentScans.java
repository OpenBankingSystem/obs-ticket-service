package ua.obs.ticket.persistence.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Files that wait for the antivirus. A claim hides a file from other replicas for a while; a verdict is stored once. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class AttachmentScans {
    public record Claimed(UUID id, UUID ticketId, byte[] content, int attempts, Instant createdAt, boolean internalNote) { }
    private final JdbcClient sql;
    AttachmentScans(JdbcClient sql) { this.sql = sql; }

    /** Newest first: people wait for a new file, while the files from before scanning may take hours. */
    public Optional<Claimed> claim(Instant now, Instant until) {
        return sql.sql("""
                UPDATE ticket.ticket_attachments a SET scan_at = :until, scan_attempts = scan_attempts + 1
                WHERE id = (SELECT id FROM ticket.ticket_attachments WHERE scan_state = 'PENDING' AND scan_at <= :now ORDER BY created_at DESC, id DESC LIMIT 1 FOR UPDATE SKIP LOCKED)
                RETURNING id, ticket_id, content, scan_attempts, created_at, (SELECT m.internal_note FROM ticket.ticket_messages m WHERE m.id = a.message_id)""")
                .param("until", Timestamp.from(until)).param("now", Timestamp.from(now))
                .query((row, n) -> new Claimed(row.getObject(1, UUID.class), row.getObject(2, UUID.class), row.getBytes(3), row.getInt(4), row.getTimestamp(5).toInstant(), row.getBoolean(6))).optional();
    }
    public void postpone(UUID id, Instant when) {
        sql.sql("UPDATE ticket.ticket_attachments SET scan_at = ? WHERE id = ? AND scan_state = 'PENDING'").params(Timestamp.from(when), id).update();
    }
    /** False when another replica was faster. */
    public boolean finish(UUID id, String finding) {
        return sql.sql("UPDATE ticket.ticket_attachments SET scan_state = CASE WHEN CAST(:finding AS varchar) IS NULL THEN 'CLEAN' ELSE 'INFECTED' END, scan_finding = :finding WHERE id = :id AND scan_state = 'PENDING'")
                .param("finding", finding, java.sql.Types.VARCHAR).param("id", id).update() == 1;
    }
}
