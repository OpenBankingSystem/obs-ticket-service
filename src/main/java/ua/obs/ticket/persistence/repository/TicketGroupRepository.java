package ua.obs.ticket.persistence.repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import ua.obs.ticket.persistence.entity.TicketGroup;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TicketGroupRepository extends JpaRepository<TicketGroup, UUID> {
    Optional<TicketGroup> findByCode(String code);

    List<TicketGroup> findByActiveTrueOrderByNameAsc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from TicketGroup g where g.id = :id")
    Optional<TicketGroup> lockById(UUID id);
}
