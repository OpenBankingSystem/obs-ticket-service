package ua.obs.ticket.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ua.obs.ticket.application.MessagePermissions;
import ua.obs.ticket.application.MessageView;
import ua.obs.ticket.application.TicketService;
import ua.obs.ticket.application.TicketView;
import ua.obs.ticket.domain.TicketStatus;
import ua.obs.ticket.web.dto.CloseTicketRequest;
import ua.obs.ticket.web.dto.CreateTicketRequest;
import ua.obs.ticket.web.dto.PageResponse;
import ua.obs.ticket.web.dto.ReplyRequest;

@RestController
@RequestMapping(value = "/api/client/v1/tickets", produces = MediaType.APPLICATION_JSON_VALUE)
public class ClientTicketController {
    private final TicketService tickets;
    private final MessagePermissions permissions;

    public ClientTicketController(TicketService tickets, MessagePermissions permissions) {
        this.tickets = tickets;
        this.permissions = permissions;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public TicketView create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateTicketRequest request) {
        return tickets.create(permissions.sender(jwt), request);
    }

    @GetMapping
    public PageResponse<TicketView> list(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) TicketStatus status,
            @RequestParam(required = false) @Size(max = 255) String query,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.from(tickets.listClient(permissions.reader(jwt), status, query, page, size));
    }

    @GetMapping("/{ticketId}")
    public TicketView get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID ticketId) {
        return tickets.getClient(ticketId, permissions.reader(jwt));
    }

    @GetMapping("/{ticketId}/thread")
    public PageResponse<MessageView> thread(
            @AuthenticationPrincipal Jwt jwt, @PathVariable UUID ticketId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return PageResponse.from(tickets.clientThread(ticketId, permissions.reader(jwt), page, size));
    }

    @PostMapping(value = "/{ticketId}/reply", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public MessageView reply(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID ticketId,
                             @Valid @RequestBody ReplyRequest request) {
        return tickets.replyClient(ticketId, permissions.sender(jwt), request);
    }

    @PutMapping(value = "/{ticketId}/close", consumes = MediaType.APPLICATION_JSON_VALUE)
    public TicketView close(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID ticketId,
                            @Valid @RequestBody CloseTicketRequest request) {
        return tickets.close(ticketId, permissions.sender(jwt), request.rating(), request.feedback());
    }
}
