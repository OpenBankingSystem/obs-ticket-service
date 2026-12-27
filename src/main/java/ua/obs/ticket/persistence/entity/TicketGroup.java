package ua.obs.ticket.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

import java.util.UUID;

@Entity
@Table(name = "ticket_groups", schema = "ticket")
@Getter
@Setter
@NoArgsConstructor
public class TicketGroup {
    @Id
    @Generated(event = EventType.INSERT)
    @ColumnDefault("uuidv7()")
    private UUID id;

    @Column(nullable = false, unique = true, length = 100)
    private String code;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(length = 1000)
    private String description;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "max_queue_size")
    private Integer maxQueueSize;

    @Column(name = "sla_response_minutes", nullable = false)
    private int slaResponseMinutes = 120;

    @Column(name = "sla_resolution_minutes", nullable = false)
    private int slaResolutionMinutes = 1440;
}
