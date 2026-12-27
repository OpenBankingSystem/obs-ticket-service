package ua.obs.ticket.web.dto;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record ReassignRequest(@NotNull UUID toManagerId) {
}
