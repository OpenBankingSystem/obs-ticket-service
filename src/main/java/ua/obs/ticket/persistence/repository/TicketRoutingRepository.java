package ua.obs.ticket.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ua.obs.ticket.domain.MessageType;
import ua.obs.ticket.persistence.entity.TicketRouting;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TicketRoutingRepository extends JpaRepository<TicketRouting, UUID> {
    Optional<TicketRouting> findByMessageTypeAndTopicCodeAndActiveTrue(MessageType messageType, String topicCode);

    Optional<TicketRouting> findByMessageTypeAndTopicCode(MessageType messageType, String topicCode);

    List<TicketRouting> findByActiveTrue();
}
