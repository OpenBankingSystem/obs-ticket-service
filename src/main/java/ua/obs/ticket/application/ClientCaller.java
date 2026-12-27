package ua.obs.ticket.application;

import java.util.Objects;
import java.util.UUID;

/**
 * A corporate user acting for their company, whose message permission the access service has just confirmed.
 * Tickets belong to the company; the user is only the author.
 */
public record ClientCaller(UUID userId, UUID companyId) {
    public ClientCaller {
        Objects.requireNonNull(userId);
        Objects.requireNonNull(companyId);
    }

    /** A ticket from before company ownership has no company and stays visible to its author only. */
    public boolean sees(UUID ticketCompany, UUID ticketAuthor) {
        return ticketCompany == null ? userId.equals(ticketAuthor) : companyId.equals(ticketCompany);
    }
}
