package ua.obs.ticket.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ResolutionRequest(@NotBlank @Size(max = 5000) String comment) {
}
