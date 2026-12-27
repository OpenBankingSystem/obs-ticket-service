package ua.obs.ticket.web;

import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ua.obs.ticket.application.GroupView;
import ua.obs.ticket.application.ManagerView;
import ua.obs.ticket.application.RoutingView;
import ua.obs.ticket.application.TicketAdministration;
import ua.obs.ticket.application.TopicView;
import ua.obs.ticket.web.dto.GroupRequest;
import ua.obs.ticket.web.dto.ManagerRequest;
import ua.obs.ticket.web.dto.RoutingRequest;
import ua.obs.ticket.web.dto.TopicRequest;

@RestController
@RequestMapping(value = "/api/bank/v1/ticket-admin", produces = MediaType.APPLICATION_JSON_VALUE)
public class TicketAdminController {
    private final TicketAdministration administration;

    public TicketAdminController(TicketAdministration administration) {
        this.administration = administration;
    }

    @GetMapping("/groups")
    public List<GroupView> groups() {
        return administration.groups();
    }

    @PostMapping(value = "/groups", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public GroupView createGroup(@Valid @RequestBody GroupRequest request) {
        return administration.createGroup(request);
    }

    @PutMapping(value = "/groups/{groupId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public GroupView updateGroup(@PathVariable UUID groupId, @Valid @RequestBody GroupRequest request) {
        return administration.updateGroup(groupId, request);
    }

    @GetMapping("/topics")
    public List<TopicView> topics() {
        return administration.allTopics();
    }

    @PostMapping(value = "/topics", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public TopicView createTopic(@Valid @RequestBody TopicRequest request) {
        return administration.createTopic(request);
    }

    @PutMapping(value = "/topics/{code}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public TopicView updateTopic(@PathVariable String code, @Valid @RequestBody TopicRequest request) {
        return administration.updateTopic(code, request);
    }

    @GetMapping("/routings")
    public List<RoutingView> routings() {
        return administration.routes();
    }

    @PutMapping(value = "/routings", consumes = MediaType.APPLICATION_JSON_VALUE)
    public RoutingView upsertRouting(@Valid @RequestBody RoutingRequest request) {
        return administration.upsertRouting(request);
    }

    @GetMapping("/managers")
    public List<ManagerView> managers(@RequestParam(required = false) UUID groupId) {
        return administration.managers(groupId);
    }

    @PutMapping(value = "/managers/{managerId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ManagerView syncManager(@PathVariable UUID managerId, @Valid @RequestBody ManagerRequest request) {
        return administration.syncManager(managerId, request);
    }
}
