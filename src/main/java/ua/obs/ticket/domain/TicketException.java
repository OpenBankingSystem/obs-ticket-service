package ua.obs.ticket.domain;

import org.springframework.http.HttpStatus;

public class TicketException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    public TicketException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }

    public static TicketException notFound() {
        return new TicketException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Resource not found");
    }

    public static TicketException forbidden() {
        return new TicketException(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Access denied");
    }

    public static TicketException conflict(String code, String message) {
        return new TicketException(HttpStatus.CONFLICT, code, message);
    }

    public static TicketException invalid(String message) {
        return new TicketException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", message);
    }
}
