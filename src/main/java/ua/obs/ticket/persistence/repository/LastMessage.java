package ua.obs.ticket.persistence.repository;

import java.util.UUID;

public interface LastMessage {
    UUID getTicketId();
    String getAuthorType();
}
