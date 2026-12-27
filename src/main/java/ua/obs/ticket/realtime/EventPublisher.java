package ua.obs.ticket.realtime;

import ua.obs.realtime.api.v1.PublishEventRequest;

@FunctionalInterface
public interface EventPublisher {
    /** Normal return acknowledges both first delivery and an already accepted identical retry. */
    void publish(PublishEventRequest event);
}
