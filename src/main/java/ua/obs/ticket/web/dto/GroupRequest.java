package ua.obs.ticket.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record GroupRequest(
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_]{0,99}") String code,
        @NotBlank @Size(max = 255) String name,
        @Size(max = 2000) String description,
        boolean active,
        @Positive Integer maxQueueSize,
        @NotNull @Positive Integer slaResponseMinutes,
        @NotNull @Positive Integer slaResolutionMinutes) {
}
