package ua.obs.ticket.application;

import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import ua.obs.ticket.domain.TicketException;

/**
 * Asks the corporate access service, on every request, whether the person may read or write the company's
 * correspondence. Without a verified corporate context or an answer, client operations are refused.
 */
public interface MessagePermissions {
    /** MESSAGES_READ/READ: list and read the company's tickets, threads and attachments. */
    ClientCaller reader(Jwt principal);

    /** MESSAGES_SEND/SEND: create tickets, reply, attach files and close them. */
    ClientCaller sender(Jwt principal);

    /** Used when the access service is not configured: nothing can be decided, so nothing is allowed. */
    static MessagePermissions unavailable() {
        return new MessagePermissions() {
            @Override public ClientCaller reader(Jwt principal) { throw down(); }
            @Override public ClientCaller sender(Jwt principal) { throw down(); }
            private TicketException down() {
                return new TicketException(HttpStatus.SERVICE_UNAVAILABLE, "ACCESS_UNAVAILABLE", "Permission service unavailable");
            }
        };
    }
}
