package ua.obs.ticket.web.dto;

import java.util.Map;

public record ApiError(String code, String message, Map<String, String> errors) {
    public ApiError(String code, String message) {
        this(code, message, Map.of());
    }
}
