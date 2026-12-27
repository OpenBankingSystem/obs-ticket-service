package ua.obs.ticket.application;

import java.util.UUID;

/** An employee already authenticated and authorized by the backoffice. */
public record BankEmployee(UUID id, String name, String email) { }
