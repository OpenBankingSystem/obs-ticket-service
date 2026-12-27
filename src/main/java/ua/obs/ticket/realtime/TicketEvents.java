package ua.obs.ticket.realtime;

import com.google.protobuf.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ua.obs.realtime.api.v1.PublishEventRequest;
import ua.obs.realtime.api.v1.Recipient;
import ua.obs.realtime.api.v1.RecipientRealm;
import ua.obs.ticket.persistence.entity.Manager;
import ua.obs.ticket.persistence.entity.Ticket;
import ua.obs.ticket.persistence.repository.ManagerRepository;

/** Records references and recipients in the same database transaction as the domain change. */
@Component
public class TicketEvents {
    private final TicketEventRows outbox;
    private final ManagerRepository managers;
    private final Clock clock;

    TicketEvents(TicketEventRows outbox, ManagerRepository managers, Clock clock) {
        this.outbox = outbox;
        this.managers = managers;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void capture(Ticket ticket, String eventType, boolean internalOnly) {
        Instant now = clock.instant();
        var recipients = new ArrayList<Recipient>();
        if (!internalOnly) recipients.add(recipient(RecipientRealm.CLIENT, ticket.getUserId()));
        managers.findByGroupId(ticket.getAssignedGroupId()).stream().filter(Manager::isActive)
                .sorted(java.util.Comparator.comparing(Manager::getId))
                .forEach(manager -> recipients.add(recipient(RecipientRealm.BANK, manager.getId())));
        // The ingress contract accepts at most 1000 recipients per immutable event.
        for (int first = 0; first < recipients.size(); first += 1000) {
            UUID eventId = outbox.nextId();
            var event = PublishEventRequest.newBuilder().setEventId(eventId.toString()).setEventType(eventType)
                .setResourceType("ticket").setResourceRef(ticket.getId().toString())
                .setResourceVersion(ticket.getVersion())
                .setOccurredAt(Timestamp.newBuilder().setSeconds(now.getEpochSecond()).setNanos(now.getNano()))
                .addAllRecipients(recipients.subList(first, Math.min(first + 1000, recipients.size()))).build();
            insert(ticket, eventId, eventType, now, event.toByteArray());
        }
    }

    private void insert(Ticket ticket, UUID eventId, String eventType, Instant now, byte[] envelope) {
        outbox.insert(eventId, ticket.getId(), eventType, ticket.getVersion(), ticket.getAssignedGroupId(), ticket.getAssignedManagerId(),
                now, envelope);
    }

    private static Recipient recipient(RecipientRealm realm, UUID userId) {
        return Recipient.newBuilder().setRealm(realm).setUserId(userId.toString()).build();
    }
}
