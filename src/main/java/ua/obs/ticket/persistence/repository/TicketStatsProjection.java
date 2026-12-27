package ua.obs.ticket.persistence.repository;

public interface TicketStatsProjection {
    long getTotal();

    long getActive();

    long getResolved();

    long getRejected();

    long getClosed();

    double getAverageResolutionMinutes();

    double getAverageSatisfaction();
}
