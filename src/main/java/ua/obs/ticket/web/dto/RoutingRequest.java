package ua.obs.ticket.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;
import ua.obs.ticket.domain.MessageType;

public record RoutingRequest(
        @NotNull MessageType type,
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_]{0,99}") String topic,
        @NotNull UUID groupId,
        boolean active) {
}
