package ua.obs.ticket.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.UUID;

@Entity
@Table(name = "managers", schema = "ticket")
@Getter
@Setter
@NoArgsConstructor
public class Manager {
    @Id
    private UUID id;

    @Column(name = "group_id", nullable = false)
    private UUID groupId;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(nullable = false, length = 255)
    private String email;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "on_vacation", nullable = false)
    private boolean onVacation;

    @Column(name = "max_concurrent_tickets")
    private Integer maxConcurrentTickets;
}
