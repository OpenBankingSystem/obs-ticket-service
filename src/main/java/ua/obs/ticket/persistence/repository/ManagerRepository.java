package ua.obs.ticket.persistence.repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import ua.obs.ticket.persistence.entity.Manager;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ManagerRepository extends JpaRepository<Manager, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Manager m where m.id = :id")
    Optional<Manager> lockById(UUID id);

    List<Manager> findByGroupId(UUID groupId);

    long countByGroupIdAndActiveTrue(UUID groupId);
}
