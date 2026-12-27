package ua.obs.ticket.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import ua.obs.ticket.domain.MessageType;
import ua.obs.ticket.domain.Priority;

public record CreateTicketRequest(
        @NotNull MessageType type,
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_]{0,99}") String topic,
        @NotBlank @Size(max = 255) String title,
        @NotBlank @Size(max = 5000) String content,
        Priority priority) {
}
