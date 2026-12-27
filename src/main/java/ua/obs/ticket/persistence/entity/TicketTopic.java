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
@Table(name = "ticket_topics", schema = "ticket")
@Getter
@Setter
@NoArgsConstructor
public class TicketTopic {
    @Id
    @Generated(event = EventType.INSERT)
    @ColumnDefault("uuidv7()")
    private UUID id;

    @Column(nullable = false, unique = true, length = 100)
    private String code;

    @Column(name = "name_uk", nullable = false, length = 255)
    private String nameUk;

    @Column(name = "name_en", nullable = false, length = 255)
    private String nameEn;

    @Column(name = "default_group_id", nullable = false)
    private UUID defaultGroupId;

    @Column(nullable = false)
    private boolean active = true;
}
