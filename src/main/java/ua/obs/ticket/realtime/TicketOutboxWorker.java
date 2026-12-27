package ua.obs.ticket.realtime;

import com.google.protobuf.InvalidProtocolBufferException;
import io.grpc.StatusRuntimeException;
import java.time.Clock;
import java.time.Instant;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ua.obs.realtime.api.v1.PublishEventRequest;

/** At least once publication, with a stable event ID and ordered references for each ticket. */
public final class TicketOutboxWorker {
    private final TicketEventRows outbox;
    private final TransactionTemplate transaction;
    private final EventPublisher publisher;
    private final Clock clock;

    TicketOutboxWorker(TicketEventRows outbox, PlatformTransactionManager transactions,
                             EventPublisher publisher, Clock clock) {
        this.outbox = outbox;
        this.transaction = new TransactionTemplate(transactions);
        this.publisher = publisher;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${ticket.realtime.poll-interval:200ms}")
    public void publishPending() { drainBatch(); }

    public int drainBatch() {
        int attempted = 0;
        while (attempted < 50 && Boolean.TRUE.equals(transaction.execute(status -> publishOne()))) attempted++;
        return attempted;
    }

    private boolean publishOne() {
        var pending = outbox.claim(clock.instant());
        if (pending.isEmpty()) return false;
        TicketEventRows.Pending event = pending.get();
        try {
            publisher.publish(PublishEventRequest.parseFrom(event.envelope()));
            outbox.sent(event.eventId(), clock.instant());
        } catch (InvalidProtocolBufferException | RuntimeException failure) {
            int attempts = event.attempts() == Integer.MAX_VALUE ? Integer.MAX_VALUE : event.attempts() + 1;
            long delay = Math.min(300_000L, 1_000L << Math.min(18, attempts - 1));
            Instant retry = clock.instant().plusMillis(delay);
            String error = failure instanceof StatusRuntimeException grpc
                    ? "GRPC_" + grpc.getStatus().getCode().name()
                    : failure instanceof InvalidProtocolBufferException ? "INVALID_ENVELOPE" : "PUBLISH_FAILED";
            // Persist only a bounded diagnostic code; transport error messages can contain credentials.
            outbox.retry(event.eventId(), attempts, retry, error);
        }
        return true;
    }

}
