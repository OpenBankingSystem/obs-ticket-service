package ua.obs.ticket.web.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record ManagerRequest(
        @NotNull UUID groupId,
        @NotBlank @Size(max = 255) String name,
        @NotBlank @Email @Size(max = 254) String email,
        boolean active,
        boolean onVacation,
        @Positive Integer maxConcurrentTickets) {
}
