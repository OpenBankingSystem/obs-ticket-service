package ua.obs.ticket.persistence.repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import ua.obs.ticket.domain.TicketStatus;
import ua.obs.ticket.persistence.entity.Ticket;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TicketRepository extends JpaRepository<Ticket, UUID>, JpaSpecificationExecutor<Ticket> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Ticket t where t.id = :id")
    Optional<Ticket> lockById(UUID id);

    long countByAssignedGroupIdAndStatusIn(UUID groupId, Collection<TicketStatus> statuses);

    long countByAssignedManagerIdAndStatusIn(UUID managerId, Collection<TicketStatus> statuses);

    List<Ticket> findByAssignedGroupId(UUID groupId);

    List<Ticket> findByAssignedManagerId(UUID managerId);

    @Query(value = """
            select count(*) as total,
                   count(*) filter (where status in ('NEW', 'ASSIGNED', 'IN_PROGRESS')) as active,
                   count(*) filter (where status = 'RESOLVED') as resolved,
                   count(*) filter (where status = 'REJECTED') as rejected,
                   count(*) filter (where status = 'CLOSED') as closed,
                   coalesce(avg(extract(epoch from (resolved_at - created_at)) / 60.0)
                       filter (where resolved_at is not null), 0.0) as "averageResolutionMinutes",
                   coalesce(avg(satisfaction_rating), 0.0) as "averageSatisfaction"
              from ticket.tickets
             where assigned_manager_id = :managerId
            """, nativeQuery = true)
    TicketStatsProjection statsByManager(UUID managerId);

    @Query(value = """
            select count(*) as total,
                   count(*) filter (where status in ('NEW', 'ASSIGNED', 'IN_PROGRESS')) as active,
                   count(*) filter (where status = 'RESOLVED') as resolved,
                   count(*) filter (where status = 'REJECTED') as rejected,
                   count(*) filter (where status = 'CLOSED') as closed,
                   coalesce(avg(extract(epoch from (resolved_at - created_at)) / 60.0)
                       filter (where resolved_at is not null), 0.0) as "averageResolutionMinutes",
                   coalesce(avg(satisfaction_rating), 0.0) as "averageSatisfaction"
              from ticket.tickets
             where assigned_group_id = :groupId
            """, nativeQuery = true)
    TicketStatsProjection statsByGroup(UUID groupId);
}
