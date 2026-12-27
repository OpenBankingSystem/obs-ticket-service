package ua.obs.ticket.persistence.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import ua.obs.ticket.persistence.entity.TicketMessage;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TicketMessageRepository extends JpaRepository<TicketMessage, UUID> {
    Page<TicketMessage> findByTicketIdOrderByCreatedAtAscIdAsc(UUID ticketId, Pageable pageable);

    Page<TicketMessage> findByTicketIdAndInternalNoteFalseOrderByCreatedAtAscIdAsc(UUID ticketId, Pageable pageable);

    Optional<TicketMessage> findByIdAndTicketId(UUID id, UUID ticketId);

    Optional<TicketMessage> findByAuthorIdAndIdempotencyKey(UUID authorId, String idempotencyKey);

    @Query(value = """
            select distinct on (ticket_id) ticket_id as "ticketId", author_type as "authorType"
              from ticket.ticket_messages
             where ticket_id in (:ticketIds) and not internal_note
             order by ticket_id, created_at desc, id desc
            """, nativeQuery = true)
    List<LastMessage> lastPublicMessages(Collection<UUID> ticketIds);
}
