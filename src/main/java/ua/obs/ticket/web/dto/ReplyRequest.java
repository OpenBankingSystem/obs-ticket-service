package ua.obs.ticket.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record ReplyRequest(@NotBlank @Size(max = 5000) String content, UUID parentMessageId) {
}
