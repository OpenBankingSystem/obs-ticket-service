package ua.obs.ticket.application;

import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ua.obs.ticket.domain.*;
import ua.obs.ticket.audit.TicketAudit;
import ua.obs.ticket.persistence.entity.*;
import ua.obs.ticket.persistence.repository.*;
import ua.obs.ticket.web.dto.*;

@Service
@Transactional(readOnly = true)
public class TicketAdministration {
    private final TicketGroupRepository groups;
    private final TicketTopicRepository topics;
    private final TicketRoutingRepository routes;
    private final ManagerRepository managers;
    private final TicketRepository tickets;
    private final TicketAudit audit;

    public TicketAdministration(TicketGroupRepository groups, TicketTopicRepository topics, TicketRoutingRepository routes,
                                ManagerRepository managers, TicketRepository tickets, TicketAudit audit) {
        this.groups = groups;
        this.topics = topics;
        this.routes = routes;
        this.managers = managers;
        this.tickets = tickets;
        this.audit = audit;
    }

    public List<GroupView> groups() { return groups.findAll().stream().map(GroupView::from).toList(); }
    public List<TopicView> allTopics() { return topics.findAll().stream().map(TopicView::from).toList(); }

    @Transactional
    public GroupView createGroup(GroupRequest request) {
        if (groups.findByCode(request.code()).isPresent()) throw TicketException.conflict("GROUP_EXISTS", "Group code already exists");
        TicketGroup group = new TicketGroup();
        configure(group, request);
        groups.saveAndFlush(group);
        audit.success(null, true, "TICKET_GROUP_CREATED", "CREATE", "TICKET_GROUP", group.getId(), null);
        return GroupView.from(group);
    }

    @Transactional
    public GroupView updateGroup(UUID groupId, GroupRequest request) {
        TicketGroup group = groups.lockById(groupId).orElseThrow(TicketException::notFound);
        if (!group.getCode().equals(request.code())) throw TicketException.invalid("Group code is immutable");
        if (!request.active() && tickets.countByAssignedGroupIdAndStatusIn(groupId, TicketStatus.ACTIVE) > 0) {
            throw TicketException.conflict("GROUP_HAS_ACTIVE_TICKETS", "Reassign or finish active tickets before disabling their group");
        }
        GroupView previous = GroupView.from(group);
        configure(group, request);
        if (previous.equals(GroupView.from(group))) return previous;
        groups.saveAndFlush(group);
        audit.success(null, true, "TICKET_GROUP_UPDATED", "UPDATE", "TICKET_GROUP", group.getId(), null);
        return GroupView.from(group);
    }

    public List<TopicView> topics(MessageType type) {
        // Return only topics whose effective route is available for the selected type.
        return topics.findByActiveTrueOrderByNameUkAsc().stream().filter(topic -> {
            TicketRouting route = type == null ? null : routes.findByMessageTypeAndTopicCode(type, topic.getCode()).orElse(null);
            return (route == null || route.isActive())
                    && groups.findById(route == null ? topic.getDefaultGroupId() : route.getGroupId()).map(TicketGroup::isActive).orElse(false);
        }).map(TopicView::from).toList();
    }

    @Transactional
    public TopicView createTopic(TopicRequest request) {
        if (topics.findByCode(request.code()).isPresent()) throw TicketException.conflict("TOPIC_EXISTS", "Topic code already exists");
        TicketTopic topic = new TicketTopic();
        configure(topic, request);
        topics.saveAndFlush(topic);
        audit.success(null, true, "TICKET_TOPIC_CREATED", "CREATE", "TICKET_TOPIC", topic.getId(), null);
        return TopicView.from(topic);
    }

    @Transactional
    public TopicView updateTopic(String code, TopicRequest request) {
        if (!code.equals(request.code())) throw TicketException.invalid("Topic code is immutable");
        TicketTopic topic = topics.findByCode(code).orElseThrow(TicketException::notFound);
        TopicView previous = TopicView.from(topic);
        configure(topic, request);
        if (previous.equals(TopicView.from(topic))) return previous;
        topics.saveAndFlush(topic);
        audit.success(null, true, "TICKET_TOPIC_UPDATED", "UPDATE", "TICKET_TOPIC", topic.getId(), null);
        return TopicView.from(topic);
    }

    public List<RoutingView> routes() { return routes.findAll().stream().map(RoutingView::from).toList(); }

    @Transactional
    public RoutingView upsertRouting(RoutingRequest request) {
        requireGroup(request.groupId(), request.active());
        topics.findByCode(request.topic()).orElseThrow(TicketException::notFound);
        TicketRouting route = routes.findByMessageTypeAndTopicCode(request.type(), request.topic()).orElseGet(TicketRouting::new);
        boolean created = route.getId() == null;
        RoutingView previous = RoutingView.from(route);
        route.setMessageType(request.type());
        route.setTopicCode(request.topic());
        route.setGroupId(request.groupId());
        route.setActive(request.active());
        if (!created && previous.equals(RoutingView.from(route))) return previous;
        routes.saveAndFlush(route);
        audit.success(null, true, created ? "TICKET_ROUTING_CREATED" : "TICKET_ROUTING_UPDATED", created ? "CREATE" : "UPDATE", "TICKET_ROUTING", route.getId(), null);
        return RoutingView.from(route);
    }

    public List<ManagerView> managers(UUID groupId) {
        if (groupId == null) return managers.findAll().stream().map(ManagerView::from).toList();
        requireGroup(groupId, false);
        return managers.findByGroupId(groupId).stream().map(ManagerView::from).toList();
    }

    @Transactional
    public ManagerView syncManager(UUID id, ManagerRequest request) {
        requireGroup(request.groupId(), request.active());
        Manager manager = managers.lockById(id).orElse(null);
        boolean created = manager == null;
        ManagerView previous = created ? null : ManagerView.from(manager);
        if (manager == null) {
            manager = new Manager();
            manager.setId(id);
        } else {
            long active = tickets.countByAssignedManagerIdAndStatusIn(id, TicketStatus.ACTIVE);
            if (active > 0 && (!request.active() || !manager.getGroupId().equals(request.groupId()))) {
                throw TicketException.conflict("MANAGER_HAS_ACTIVE_TICKETS", "Reassign or finish active tickets before moving or disabling their manager");
            }
        }
        manager.setGroupId(request.groupId());
        manager.setName(TicketService.text(request.name(), 255));
        manager.setEmail(TicketService.text(request.email(), 255));
        manager.setActive(request.active());
        manager.setOnVacation(request.onVacation());
        positive(request.maxConcurrentTickets());
        manager.setMaxConcurrentTickets(request.maxConcurrentTickets());
        if (!created && previous.equals(ManagerView.from(manager))) return previous;
        managers.saveAndFlush(manager);
        audit.success(null, true, created ? "TICKET_MANAGER_CREATED" : "TICKET_MANAGER_UPDATED", created ? "CREATE" : "UPDATE", "TICKET_MANAGER", manager.getId(), null);
        return ManagerView.from(manager);
    }

    private void configure(TicketGroup group, GroupRequest request) {
        code(request.code());
        if (request.slaResponseMinutes() == null || request.slaResolutionMinutes() == null) throw TicketException.invalid("SLA values are required");
        positive(request.maxQueueSize());
        positive(request.slaResponseMinutes());
        positive(request.slaResolutionMinutes());
        group.setCode(request.code());
        group.setName(TicketService.text(request.name(), 255));
        if (request.description() != null && request.description().length() > 1000) throw TicketException.invalid("Description exceeds 1000 characters");
        group.setDescription(request.description());
        group.setActive(request.active());
        group.setMaxQueueSize(request.maxQueueSize());
        group.setSlaResponseMinutes(request.slaResponseMinutes());
        group.setSlaResolutionMinutes(request.slaResolutionMinutes());
    }

    private void configure(TicketTopic topic, TopicRequest request) {
        requireGroup(request.defaultGroupId(), request.active());
        code(request.code());
        topic.setCode(request.code());
        topic.setNameUk(TicketService.text(request.nameUk(), 255));
        topic.setNameEn(TicketService.text(request.nameEn(), 255));
        topic.setDefaultGroupId(request.defaultGroupId());
        topic.setActive(request.active());
    }

    private void requireGroup(UUID id, boolean active) {
        TicketGroup group = groups.findById(id).orElseThrow(TicketException::notFound);
        if (active && !group.isActive()) throw TicketException.conflict("GROUP_UNAVAILABLE", "Support group is unavailable");
    }

    private static void code(String code) {
        if (code == null || !code.matches("[A-Z][A-Z0-9_]{0,99}")) throw TicketException.invalid("Invalid dictionary code");
    }

    private static void positive(Integer value) {
        if (value != null && value < 1) throw TicketException.invalid("Limits must be positive");
    }
}
