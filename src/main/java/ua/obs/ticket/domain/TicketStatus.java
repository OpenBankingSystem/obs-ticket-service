package ua.obs.ticket.domain;

import java.util.Set;

public enum TicketStatus {
    NEW, ASSIGNED, IN_PROGRESS, RESOLVED, CLOSED, REJECTED;

    public static final Set<TicketStatus> ACTIVE = Set.of(NEW, ASSIGNED, IN_PROGRESS);

    public boolean isActive() { return ACTIVE.contains(this); }
}
