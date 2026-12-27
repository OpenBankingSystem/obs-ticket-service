package ua.obs.ticket.web;

import java.util.Arrays;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ua.obs.ticket.application.TicketAdministration;
import ua.obs.ticket.application.TopicView;
import ua.obs.ticket.domain.MessageType;
import ua.obs.ticket.web.dto.TicketTypeResponse;

@RestController
public class TicketDictionaryController {
    private final TicketAdministration administration;

    public TicketDictionaryController(TicketAdministration administration) {
        this.administration = administration;
    }

    @GetMapping(value = "/api/v1/ticket-topics", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<TopicView> topics(@RequestParam(required = false) MessageType type) {
        return administration.topics(type);
    }

    @GetMapping(value = "/api/v1/ticket-types", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<TicketTypeResponse> types() {
        return Arrays.stream(MessageType.values())
                .map(type -> new TicketTypeResponse(type.name(), type.getUkrName(), type.getEngName()))
                .toList();
    }
}
