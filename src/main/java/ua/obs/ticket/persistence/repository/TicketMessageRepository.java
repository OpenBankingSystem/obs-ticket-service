package ua.obs.ticket.persistence.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import ua.obs.ticket.persistence.entity.TicketMessage;

import java.util.Optional;
import java.util.UUID;

public interface TicketMessageRepository extends JpaRepository<TicketMessage, UUID> {
    Page<TicketMessage> findByTicketIdOrderByCreatedAtAscIdAsc(UUID ticketId, Pageable pageable);

    Page<TicketMessage> findByTicketIdAndInternalNoteFalseOrderByCreatedAtAscIdAsc(UUID ticketId, Pageable pageable);

    Optional<TicketMessage> findByIdAndTicketId(UUID id, UUID ticketId);
}
