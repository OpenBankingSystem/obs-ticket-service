package ua.obs.ticket.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record TopicRequest(
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_]{0,99}") String code,
        @NotBlank @Size(max = 255) String nameUk,
        @NotBlank @Size(max = 255) String nameEn,
        @NotNull UUID defaultGroupId,
        boolean active) {
}
