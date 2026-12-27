package ua.obs.ticket.application;

public record TicketStats(long total, long active, long resolved, long rejected, long closed,
                          double averageResolutionMinutes, double averageSatisfaction, long activeManagers) { }
