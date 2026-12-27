package ua.obs.ticket.web.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

public record CloseTicketRequest(@Min(1) @Max(5) Integer rating, @Size(max = 2000) String feedback) {
}
