package ua.obs.ticket.application;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ua.obs.ticket.domain.*;
import ua.obs.ticket.persistence.entity.*;
import ua.obs.ticket.persistence.repository.*;
import ua.obs.ticket.realtime.TicketEvents;
import ua.obs.ticket.audit.TicketAudit;
import ua.obs.ticket.web.dto.CreateTicketRequest;
import ua.obs.ticket.web.dto.ReplyRequest;

@Service
@Transactional(readOnly = true)
public class TicketService {
    private final TicketRepository tickets;
    private final TicketMessageRepository messages;
    private final TicketGroupRepository groups;
    private final TicketTopicRepository topics;
    private final TicketRoutingRepository routes;
    private final ManagerRepository managers;
    private final Clock clock;
    private final TicketEvents events;
    private final TicketAudit audit;

    public TicketService(TicketRepository tickets, TicketMessageRepository messages,
                         TicketGroupRepository groups, TicketTopicRepository topics,
                         TicketRoutingRepository routes, ManagerRepository managers, Clock clock, TicketEvents events, TicketAudit audit) {
        this.tickets = tickets;
        this.messages = messages;
        this.groups = groups;
        this.topics = topics;
        this.routes = routes;
        this.managers = managers;
        this.clock = clock;
        this.events = events;
        this.audit = audit;
    }

    @Transactional
    public TicketView create(ClientCaller caller, CreateTicketRequest request) {
        UUID userId = caller.userId();
        if (request.type() == null || request.topic() == null) throw TicketException.invalid("Type and topic are required");
        String title = text(request.title(), 255);
        String content = text(request.content(), 5000);
        TicketTopic topic = topics.findByCode(request.topic()).filter(TicketTopic::isActive)
                .orElseThrow(() -> TicketException.invalid("Topic is unavailable"));
        TicketRouting route = routes.findByMessageTypeAndTopicCode(request.type(), topic.getCode()).orElse(null);
        if (route != null && !route.isActive()) {
            throw TicketException.conflict("ROUTE_DISABLED", "This type and topic are unavailable");
        }
        UUID groupId = route == null ? topic.getDefaultGroupId() : route.getGroupId();
        TicketGroup group = groups.lockById(groupId).filter(TicketGroup::isActive)
                .orElseThrow(() -> TicketException.conflict("GROUP_UNAVAILABLE", "Support group is unavailable"));
        if (group.getMaxQueueSize() != null
                && tickets.countByAssignedGroupIdAndStatusIn(groupId, TicketStatus.ACTIVE) >= group.getMaxQueueSize()) {
            throw TicketException.conflict("QUEUE_FULL", "Support group queue is full");
        }
        Instant now = clock.instant();
        Ticket ticket = new Ticket();
        ticket.setUserId(userId);
        ticket.setClientId(caller.companyId());
        ticket.setMessageType(request.type());
        ticket.setTopicCode(topic.getCode());
        ticket.setTitle(title);
        ticket.setPriority(request.priority() == null ? Priority.NORMAL : request.priority());
        ticket.setAssignedGroupId(groupId);
        ticket.setCreatedAt(now);
        ticket.setUpdatedAt(now);
        tickets.saveAndFlush(ticket);
        addMessage(ticket, null, userId, AuthorType.USER, content, false);
        events.capture(ticket, "ticket.created", false);
        audit.success(userId, false, caller.companyId(), "TICKET_CREATED", "CREATE", "TICKET", ticket.getId(), ticket.getVersion());
        return TicketView.from(ticket);
    }

    /** The company's correspondence, plus the caller's own tickets from before company ownership. */
    public Page<TicketView> listClient(ClientCaller caller, TicketStatus status, String query, int page, int size) {
        Specification<Ticket> visible = (root, criteria, cb) -> cb.or(cb.equal(root.get("clientId"), caller.companyId()),
                cb.and(cb.isNull(root.get("clientId")), cb.equal(root.get("userId"), caller.userId())));
        return tickets.findAll(filtered(visible, status, query), newest(page, size)).map(TicketView::from);
    }

    public Page<TicketView> listManager(UUID managerId, TicketStatus status, String query, int page, int size) {
        Manager manager = activeManager(managerId);
        Specification<Ticket> spec = equal("assignedManagerId", managerId).and(equal("assignedGroupId", manager.getGroupId()));
        return tickets.findAll(filtered(spec, status, query), newest(page, size)).map(TicketView::from);
    }

    public Page<TicketView> queue(UUID managerId, int page, int size) {
        Manager manager = activeManager(managerId);
        Specification<Ticket> spec = equal("assignedGroupId", manager.getGroupId()).and(equal("status", TicketStatus.NEW))
                .and((root, query, cb) -> cb.isNull(root.get("assignedManagerId")));
        return tickets.findAll(spec, page(page, size, Sort.by("createdAt", "id"))).map(TicketView::from);
    }

    public TicketView getClient(UUID ticketId, ClientCaller caller) { return TicketView.from(clientTicket(ticketId, caller, false)); }
    public TicketView getManager(UUID ticketId, UUID managerId) { return TicketView.from(managerTicket(ticketId, managerId, false)); }

    public Page<MessageView> clientThread(UUID ticketId, ClientCaller caller, int page, int size) {
        clientTicket(ticketId, caller, false);
        return messages.findByTicketIdAndInternalNoteFalseOrderByCreatedAtAscIdAsc(ticketId, page(page, size, Sort.unsorted()))
                .map(MessageView::from);
    }

    public Page<MessageView> managerThread(UUID ticketId, UUID managerId, int page, int size) {
        managerTicket(ticketId, managerId, false);
        return messages.findByTicketIdOrderByCreatedAtAscIdAsc(ticketId, page(page, size, Sort.unsorted())).map(MessageView::from);
    }

    @Transactional
    public TicketView claim(UUID ticketId, UUID managerId) {
        Ticket ticket = locked(ticketId);
        Manager manager = availableManager(managerId);
        checkGroup(ticket, manager);
        if (ticket.getStatus() != TicketStatus.NEW || ticket.getAssignedManagerId() != null) {
            throw TicketException.conflict("ALREADY_ASSIGNED", "Ticket is no longer available for assignment");
        }
        checkCapacity(manager);
        ticket.setAssignedManagerId(managerId);
        ticket.setAssignedAt(clock.instant());
        ticket.setStatus(TicketStatus.ASSIGNED);
        TicketView result = save(ticket, "ticket.assigned", false);
        audit.success(managerId, true, ticket.getClientId(), "TICKET_CLAIMED", "UPDATE", "TICKET", ticket.getId(), ticket.getVersion());
        return result;
    }

    @Transactional
    public TicketView markRead(UUID ticketId, UUID managerId) {
        Ticket ticket = assignedTicket(ticketId, managerId);
        requireActive(ticket);
        if (ticket.getReadAt() != null && ticket.getStatus() == TicketStatus.IN_PROGRESS) return TicketView.from(ticket);
        read(ticket);
        TicketView result = save(ticket, "ticket.status.changed", false);
        audit.success(managerId, true, ticket.getClientId(), "TICKET_READ_STATE_CHANGED", "UPDATE", "TICKET", ticket.getId(), ticket.getVersion());
        return result;
    }

    @Transactional
    public TicketView reassign(UUID ticketId, UUID managerId, UUID toManagerId) {
        Ticket ticket = assignedTicket(ticketId, managerId);
        requireActive(ticket);
        if (Objects.equals(managerId, toManagerId)) throw TicketException.invalid("Choose another manager");
        Manager target = availableManager(toManagerId);
        checkGroup(ticket, target);
        checkCapacity(target);
        ticket.setAssignedManagerId(toManagerId);
        ticket.setAssignedAt(clock.instant());
        ticket.setStatus(TicketStatus.ASSIGNED);
        ticket.setReassignCount(ticket.getReassignCount() + 1);
        TicketView result = save(ticket, "ticket.reassigned", false);
        audit.success(managerId, true, ticket.getClientId(), "TICKET_REASSIGNED", "UPDATE", "TICKET", ticket.getId(), ticket.getVersion());
        return result;
    }

    @Transactional
    public TicketView resolve(UUID ticketId, UUID managerId, String comment) {
        Ticket ticket = assignedTicket(ticketId, managerId);
        requireActive(ticket);
        String resolution = text(comment, 5000);
        read(ticket);
        // A resolution is part of the customer-visible conversation, not just ticket metadata.
        addMessage(ticket, null, managerId, AuthorType.MANAGER, resolution, false);
        ticket.setResolutionComment(resolution);
        ticket.setResolvedAt(clock.instant());
        ticket.setStatus(TicketStatus.RESOLVED);
        TicketView result = save(ticket, "ticket.status.changed", false);
        audit.success(managerId, true, ticket.getClientId(), "TICKET_RESOLVED", "UPDATE", "TICKET", ticket.getId(), ticket.getVersion());
        return result;
    }

    @Transactional
    public TicketView reject(UUID ticketId, UUID managerId, String reason) {
        Ticket ticket = assignedTicket(ticketId, managerId);
        requireActive(ticket);
        String rejection = text(reason, 5000);
        read(ticket);
        addMessage(ticket, null, managerId, AuthorType.MANAGER, rejection, false);
        ticket.setResolutionComment(rejection);
        ticket.setStatus(TicketStatus.REJECTED);
        TicketView result = save(ticket, "ticket.status.changed", false);
        audit.success(managerId, true, ticket.getClientId(), "TICKET_REJECTED", "UPDATE", "TICKET", ticket.getId(), ticket.getVersion());
        return result;
    }

    @Transactional
    public TicketView close(UUID ticketId, ClientCaller caller, Integer rating, String feedback) {
        UUID userId = caller.userId();
        Ticket ticket = clientTicket(ticketId, caller, true);
        if (ticket.getStatus() == TicketStatus.CLOSED) {
            throw TicketException.conflict("TICKET_CLOSED", "Ticket is already closed");
        }
        if (rating != null && (rating < 1 || rating > 5)) throw TicketException.invalid("Rating must be between 1 and 5");
        if (feedback != null && feedback.length() > 2000) throw TicketException.invalid("Feedback exceeds 2000 characters");
        ticket.setSatisfactionRating(rating);
        ticket.setUserFeedback(feedback == null ? null : feedback.trim());
        ticket.setClosedAt(clock.instant());
        ticket.setStatus(TicketStatus.CLOSED);
        TicketView result = save(ticket, "ticket.status.changed", false);
        audit.success(userId, false, caller.companyId(), "TICKET_CLOSED", "UPDATE", "TICKET", ticket.getId(), ticket.getVersion());
        return result;
    }

    @Transactional
    public MessageView replyClient(UUID ticketId, ClientCaller caller, ReplyRequest request) {
        UUID userId = caller.userId();
        Ticket ticket = clientTicket(ticketId, caller, true);
        requireActive(ticket);
        checkParent(ticketId, request.parentMessageId(), false);
        TicketMessage message = addMessage(ticket, request.parentMessageId(), userId, AuthorType.USER,
                text(request.content(), 5000), false, caller.companyId());
        save(ticket, "ticket.message.created", false);
        return MessageView.from(message);
    }

    @Transactional
    public MessageView replyManager(UUID ticketId, UUID managerId, ReplyRequest request) {
        Ticket ticket = assignedTicket(ticketId, managerId);
        requireActive(ticket);
        checkParent(ticketId, request.parentMessageId(), false);
        TicketMessage message = addMessage(ticket, request.parentMessageId(), managerId, AuthorType.MANAGER,
                text(request.content(), 5000), false);
        read(ticket);
        save(ticket, "ticket.message.created", false);
        return MessageView.from(message);
    }

    @Transactional
    public MessageView note(UUID ticketId, UUID managerId, String content) {
        Ticket ticket = assignedTicket(ticketId, managerId);
        requireActive(ticket);
        TicketMessage message = addMessage(ticket, null, managerId, AuthorType.MANAGER, text(content, 5000), true);
        save(ticket, "ticket.note.created", true);
        return MessageView.from(message);
    }

    public TicketStats stats(UUID managerId) {
        activeManager(managerId);
        return stats(tickets.statsByManager(managerId), 1);
    }

    public TicketStats groupStats(UUID managerId) {
        UUID groupId = activeManager(managerId).getGroupId();
        return stats(tickets.statsByGroup(groupId), managers.countByGroupIdAndActiveTrue(groupId));
    }

    /** Another company's ticket is reported as missing, never as forbidden. */
    Ticket clientTicket(UUID ticketId, ClientCaller caller, boolean lock) {
        Ticket ticket = lock ? locked(ticketId) : tickets.findById(ticketId).orElseThrow(TicketException::notFound);
        if (!caller.sees(ticket.getClientId(), ticket.getUserId())) throw TicketException.notFound();
        return ticket;
    }

    Ticket managerTicket(UUID ticketId, UUID managerId, boolean lock) {
        Manager manager = activeManager(managerId);
        Ticket ticket = lock ? locked(ticketId) : tickets.findById(ticketId).orElseThrow(TicketException::notFound);
        checkGroup(ticket, manager);
        return ticket;
    }

    Ticket assignedTicket(UUID ticketId, UUID managerId) {
        Ticket ticket = managerTicket(ticketId, managerId, true);
        if (!managerId.equals(ticket.getAssignedManagerId())) throw TicketException.forbidden();
        return ticket;
    }

    TicketMessage visibleMessage(UUID ticketId, UUID messageId, boolean manager) {
        TicketMessage message = messages.findByIdAndTicketId(messageId, ticketId).orElseThrow(TicketException::notFound);
        if (!manager && message.isInternalNote()) throw TicketException.notFound();
        return message;
    }

    private void checkParent(UUID ticketId, UUID parentId, boolean internal) {
        if (parentId != null) visibleMessage(ticketId, parentId, internal);
    }

    private Ticket locked(UUID ticketId) { return tickets.lockById(ticketId).orElseThrow(TicketException::notFound); }

    private Manager activeManager(UUID managerId) {
        Manager manager = managers.findById(managerId).filter(Manager::isActive).orElseThrow(TicketException::forbidden);
        if (!groups.findById(manager.getGroupId()).map(TicketGroup::isActive).orElse(false)) throw TicketException.forbidden();
        return manager;
    }

    private Manager availableManager(UUID managerId) {
        Manager manager = managers.lockById(managerId).filter(Manager::isActive).orElseThrow(TicketException::forbidden);
        if (manager.isOnVacation()) throw TicketException.conflict("MANAGER_UNAVAILABLE", "Manager is on vacation");
        if (!groups.findById(manager.getGroupId()).map(TicketGroup::isActive).orElse(false)) throw TicketException.forbidden();
        return manager;
    }

    private void checkGroup(Ticket ticket, Manager manager) {
        if (!ticket.getAssignedGroupId().equals(manager.getGroupId())) throw TicketException.forbidden();
    }

    private void checkCapacity(Manager manager) {
        if (manager.getMaxConcurrentTickets() != null
                && tickets.countByAssignedManagerIdAndStatusIn(manager.getId(), TicketStatus.ACTIVE) >= manager.getMaxConcurrentTickets()) {
            throw TicketException.conflict("MANAGER_CAPACITY", "Manager has reached the active ticket limit");
        }
    }

    static void requireActive(Ticket ticket) {
        if (!ticket.getStatus().isActive()) throw TicketException.conflict("TICKET_FINAL", "Ticket no longer accepts changes");
    }

    private void read(Ticket ticket) {
        if (ticket.getReadAt() == null) {
            ticket.setReadAt(clock.instant());
            long elapsed = Math.max(0, ChronoUnit.MINUTES.between(ticket.getCreatedAt(), ticket.getReadAt()));
            ticket.setResponseTimeMinutes((int) Math.min(elapsed, Integer.MAX_VALUE));
        }
        ticket.setStatus(TicketStatus.IN_PROGRESS);
    }

    TicketView save(Ticket ticket, String eventType, boolean internalOnly) {
        ticket.setUpdatedAt(clock.instant());
        tickets.saveAndFlush(ticket);
        events.capture(ticket, eventType, internalOnly);
        return TicketView.from(ticket);
    }

    private TicketMessage addMessage(Ticket ticket, UUID parentId, UUID authorId, AuthorType authorType, String content, boolean internal) {
        return addMessage(ticket, parentId, authorId, authorType, content, internal, ticket.getClientId());
    }

    private TicketMessage addMessage(Ticket ticket, UUID parentId, UUID authorId, AuthorType authorType, String content, boolean internal, UUID clientId) {
        TicketMessage message = new TicketMessage();
        message.setTicketId(ticket.getId());
        message.setParentMessageId(parentId);
        message.setAuthorId(authorId);
        message.setAuthorType(authorType);
        message.setContent(content);
        message.setInternalNote(internal);
        message.setCreatedAt(clock.instant());
        messages.saveAndFlush(message);
        audit.success(authorId, authorType == AuthorType.MANAGER, clientId, internal ? "TICKET_NOTE_CREATED" : "TICKET_MESSAGE_CREATED", "CREATE", "TICKET_MESSAGE", message.getId(), null);
        return message;
    }

    static String text(String text, int limit) {
        if (text == null || text.isBlank() || text.length() > limit) throw TicketException.invalid("Text must contain 1 to " + limit + " characters");
        return text.trim();
    }

    private static Specification<Ticket> equal(String field, Object value) {
        return (root, query, cb) -> cb.equal(root.get(field), value);
    }

    private static Specification<Ticket> filtered(Specification<Ticket> spec, TicketStatus status, String query) {
        if (status != null) spec = spec.and(equal("status", status));
        if (query != null && !query.isBlank()) {
            if (query.length() > 255) throw TicketException.invalid("Search text exceeds 255 characters");
            String pattern = "%" + query.trim().toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            spec = spec.and((root, q, cb) -> {
                var subquery = q.subquery(UUID.class);
                var message = subquery.from(TicketMessage.class);
                subquery.select(message.get("id")).where(cb.equal(message.get("ticketId"), root.get("id")),
                        cb.isFalse(message.get("internalNote")), cb.like(cb.lower(message.get("content")), pattern, '\\'));
                return cb.or(cb.like(cb.lower(root.get("title")), pattern, '\\'), cb.exists(subquery));
            });
        }
        return spec;
    }

    private static Pageable newest(int page, int size) { return page(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id")); }

    private static Pageable page(int page, int size, Sort sort) {
        if (page < 0 || size < 1 || size > 100) throw TicketException.invalid("Page must be nonnegative and size between 1 and 100");
        return PageRequest.of(page, size, sort);
    }

    private static TicketStats stats(TicketStatsProjection p, long managers) {
        return new TicketStats(p.getTotal(), p.getActive(), p.getResolved(), p.getRejected(), p.getClosed(),
                p.getAverageResolutionMinutes(), p.getAverageSatisfaction(), managers);
    }
}
