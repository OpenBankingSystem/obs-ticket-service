package ua.obs.ticket.realtime;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.annotation.Id;
import org.springframework.data.jdbc.repository.query.Modifying;
import org.springframework.data.jdbc.repository.query.Query;
import org.springframework.data.relational.core.mapping.Table;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Spring Data JDBC repository of {@code ticket.event_outbox}: ordered per ticket, claimed with row locks that skip other workers. */
interface TicketEventRows extends Repository<TicketEventRows.Row, UUID> {
    @Table(schema = "ticket", value = "event_outbox")
    record Row(@Id UUID eventId, UUID ticketId, String eventType, long resourceVersion, UUID assignedGroupId, UUID assignedManagerId,
            Instant occurredAt, byte[] envelope, int attempts, Instant nextAttemptAt, String lastError, Instant sentAt) { }

    record Pending(UUID eventId, byte[] envelope, int attempts) { }

    @Query("select uuidv7()")
    UUID nextId();

    @Modifying
    @Query("""
            insert into ticket.event_outbox
                (event_id, ticket_id, event_type, resource_version, assigned_group_id,
                 assigned_manager_id, occurred_at, envelope, next_attempt_at)
            values (:event, :ticket, :type, :version, :group, :manager, :now, :envelope, :now)
            """)
    void insert(@Param("event") UUID eventId, @Param("ticket") UUID ticketId, @Param("type") String eventType, @Param("version") long version,
            @Param("group") UUID groupId, @Param("manager") UUID managerId, @Param("now") Instant now, @Param("envelope") byte[] envelope);

    @Query("""
            select e.event_id, e.envelope, e.attempts from ticket.event_outbox e
             where e.sent_at is null and e.next_attempt_at <= :now
               and not exists (
                   select 1 from ticket.event_outbox older
                    where older.ticket_id = e.ticket_id and older.sent_at is null
                      and (older.resource_version, older.event_id) < (e.resource_version, e.event_id))
             order by e.occurred_at, e.event_id
             limit 1 for update of e skip locked
            """)
    Optional<Pending> claim(@Param("now") Instant now);

    @Modifying
    @Query("update ticket.event_outbox set sent_at = :now, last_error = null where event_id = :event")
    void sent(@Param("event") UUID eventId, @Param("now") Instant now);

    @Modifying
    @Query("""
            update ticket.event_outbox set attempts = :attempts, next_attempt_at = :retry, last_error = :error
             where event_id = :event
            """)
    void retry(@Param("event") UUID eventId, @Param("attempts") int attempts, @Param("retry") Instant retry, @Param("error") String error);
}
