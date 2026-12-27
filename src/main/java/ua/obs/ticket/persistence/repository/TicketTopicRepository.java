package ua.obs.ticket.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ua.obs.ticket.persistence.entity.TicketTopic;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TicketTopicRepository extends JpaRepository<TicketTopic, UUID> {
    Optional<TicketTopic> findByCode(String code);

    List<TicketTopic> findByActiveTrueOrderByNameUkAsc();
}
