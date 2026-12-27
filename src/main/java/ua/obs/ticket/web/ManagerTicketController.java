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
import ua.obs.ticket.application.MessageView;
import ua.obs.ticket.application.TicketService;
import ua.obs.ticket.application.TicketStats;
import ua.obs.ticket.application.TicketView;
import ua.obs.ticket.domain.TicketStatus;
import ua.obs.ticket.security.JwtIdentity;
import ua.obs.ticket.web.dto.NoteRequest;
import ua.obs.ticket.web.dto.PageResponse;
import ua.obs.ticket.web.dto.ReassignRequest;
import ua.obs.ticket.web.dto.ReplyRequest;
import ua.obs.ticket.web.dto.ResolutionRequest;

@RestController
@RequestMapping(value = "/api/bank/v1/tickets", produces = MediaType.APPLICATION_JSON_VALUE)
public class ManagerTicketController {
    private final TicketService tickets;

    public ManagerTicketController(TicketService tickets) {
        this.tickets = tickets;
    }

    @GetMapping
    public PageResponse<TicketView> list(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) TicketStatus status,
            @RequestParam(required = false) @Size(max = 255) String query,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.from(tickets.listManager(JwtIdentity.subject(jwt), status, query, page, size));
    }

    @GetMapping("/queue")
    public PageResponse<TicketView> queue(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.from(tickets.queue(JwtIdentity.subject(jwt), page, size));
    }

    @GetMapping("/stats")
    public TicketStats stats(@AuthenticationPrincipal Jwt jwt) {
        return tickets.stats(JwtIdentity.subject(jwt));
    }

    @GetMapping("/group-stats")
    public TicketStats groupStats(@AuthenticationPrincipal Jwt jwt) {
        return tickets.groupStats(JwtIdentity.subject(jwt));
    }

    @GetMapping("/{ticketId}")
    public TicketView get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID ticketId) {
        return tickets.getManager(ticketId, JwtIdentity.subject(jwt));
    }

    @GetMapping("/{ticketId}/thread")
    public PageResponse<MessageView> thread(
            @AuthenticationPrincipal Jwt jwt, @PathVariable UUID ticketId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return PageResponse.from(tickets.managerThread(ticketId, JwtIdentity.subject(jwt), page, size));
    }

    @PostMapping("/{ticketId}/claim")
    public TicketView claim(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID ticketId) {
        return tickets.claim(ticketId, JwtIdentity.subject(jwt));
    }

    @PutMapping("/{ticketId}/read")
    public TicketView read(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID ticketId) {
        return tickets.markRead(ticketId, JwtIdentity.subject(jwt));
    }

    @PutMapping(value = "/{ticketId}/reassign", consumes = MediaType.APPLICATION_JSON_VALUE)
    public TicketView reassign(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID ticketId,
                               @Valid @RequestBody ReassignRequest request) {
        return tickets.reassign(ticketId, JwtIdentity.subject(jwt), request.toManagerId());
    }

    @PutMapping(value = "/{ticketId}/resolve", consumes = MediaType.APPLICATION_JSON_VALUE)
    public TicketView resolve(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID ticketId,
                              @Valid @RequestBody ResolutionRequest request) {
        return tickets.resolve(ticketId, JwtIdentity.subject(jwt), request.comment());
    }

    @PutMapping(value = "/{ticketId}/reject", consumes = MediaType.APPLICATION_JSON_VALUE)
    public TicketView reject(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID ticketId,
                             @Valid @RequestBody ResolutionRequest request) {
        return tickets.reject(ticketId, JwtIdentity.subject(jwt), request.comment());
    }

    @PostMapping(value = "/{ticketId}/reply", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public MessageView reply(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID ticketId,
                             @Valid @RequestBody ReplyRequest request) {
        return tickets.replyManager(ticketId, JwtIdentity.subject(jwt), request);
    }

    @PostMapping(value = "/{ticketId}/notes", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public MessageView note(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID ticketId,
                            @Valid @RequestBody NoteRequest request) {
        return tickets.note(ticketId, JwtIdentity.subject(jwt), request.content());
    }
}
