package ua.obs.ticket.application;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ua.obs.ticket.domain.AuthorType;
import ua.obs.ticket.domain.TicketException;
import ua.obs.ticket.domain.TicketStatus;
import ua.obs.ticket.persistence.entity.*;
import ua.obs.ticket.persistence.repository.*;

/** Reads for backoffice employees, whose permissions cover every support group. Changes go through {@link TicketService}. */
@Service
@Transactional(readOnly = true)
public class BackofficeTickets {
    public enum Queue { ALL, UNASSIGNED, MINE }
    public record Filter(Queue queue, TicketStatus status, String query, UUID clientId) { }
    public record Summary(Ticket ticket, String topicName, String groupName, String employeeName, boolean awaitingReply) { }
    public record Entry(TicketMessage message, String employeeName, List<AttachmentView> attachments) { }
    public record Thread(Summary ticket, List<Entry> messages, long total) { }

    private final TicketRepository tickets;
    private final TicketMessageRepository messages;
    private final TicketAttachmentRepository attachments;
    private final AttachmentScanning scanning;
    private final TicketTopicRepository topics;
    private final TicketGroupRepository groups;
    private final ManagerRepository managers;

    public BackofficeTickets(TicketRepository tickets, TicketMessageRepository messages, TicketAttachmentRepository attachments, AttachmentScanning scanning,
                             TicketTopicRepository topics, TicketGroupRepository groups, ManagerRepository managers) {
        this.tickets = tickets;
        this.messages = messages;
        this.attachments = attachments;
        this.scanning = scanning;
        this.topics = topics;
        this.groups = groups;
        this.managers = managers;
    }

    public Page<Summary> list(UUID employeeId, Filter filter, int page, int size) {
        checkPage(page, size);
        Specification<Ticket> spec = switch (filter.queue()) {
            case ALL -> (root, query, cb) -> cb.conjunction();
            case UNASSIGNED -> (root, query, cb) -> cb.and(cb.equal(root.get("status"), TicketStatus.NEW), cb.isNull(root.get("assignedManagerId")));
            case MINE -> TicketService.equal("assignedManagerId", employeeId);
        };
        if (filter.clientId() != null) spec = spec.and(TicketService.equal("clientId", filter.clientId()));
        Sort sort = filter.queue() == Queue.UNASSIGNED ? Sort.by("createdAt", "id") : Sort.by(Sort.Direction.DESC, "updatedAt", "id");
        var found = tickets.findAll(TicketService.filtered(spec, filter.status(), filter.query()), PageRequest.of(page, size, sort));
        var summaries = summaries(found.getContent()).stream().collect(Collectors.toMap(item -> item.ticket().getId(), Function.identity()));
        return found.map(ticket -> summaries.get(ticket.getId()));
    }

    public Summary summary(UUID ticketId) {
        return summaries(List.of(tickets.findById(ticketId).orElseThrow(TicketException::notFound))).getFirst();
    }

    public Thread thread(UUID ticketId, int page, int size) {
        checkPage(page, size);
        Summary ticket = summary(ticketId);
        var found = messages.findByTicketIdOrderByCreatedAtAscIdAsc(ticketId, PageRequest.of(page, size));
        return new Thread(ticket, entries(found.getContent()), found.getTotalElements());
    }

    public Entry message(UUID ticketId, UUID messageId) {
        return entries(List.of(messages.findByIdAndTicketId(messageId, ticketId).orElseThrow(TicketException::notFound))).getFirst();
    }

    public AttachmentDownload download(UUID ticketId, UUID attachmentId) {
        TicketAttachment file = attachments.findByIdAndTicketId(attachmentId, ticketId).orElseThrow(TicketException::notFound);
        scanning.requireAvailable(file.getScanState());
        return new AttachmentDownload(file.getFileName(), file.getContentType(), file.getContent());
    }

    private List<Summary> summaries(List<Ticket> found) {
        if (found.isEmpty()) return List.of();
        Map<String, String> topicNames = topics.findAll().stream().collect(Collectors.toMap(TicketTopic::getCode, TicketTopic::getNameUk));
        Map<UUID, String> groupNames = groups.findAll().stream().collect(Collectors.toMap(TicketGroup::getId, TicketGroup::getName));
        Map<UUID, String> names = names(found.stream().map(Ticket::getAssignedManagerId).toList());
        Map<UUID, String> last = messages.lastPublicMessages(found.stream().map(Ticket::getId).toList()).stream()
                .collect(Collectors.toMap(LastMessage::getTicketId, LastMessage::getAuthorType));
        return found.stream().map(ticket -> new Summary(ticket, topicNames.get(ticket.getTopicCode()), groupNames.get(ticket.getAssignedGroupId()),
                ticket.getAssignedManagerId() == null ? null : names.get(ticket.getAssignedManagerId()),
                ticket.getStatus().isActive() && AuthorType.USER.name().equals(last.get(ticket.getId())))).toList();
    }

    private List<Entry> entries(List<TicketMessage> found) {
        if (found.isEmpty()) return List.of();
        Map<UUID, String> names = names(found.stream().filter(message -> message.getAuthorType() == AuthorType.MANAGER).map(TicketMessage::getAuthorId).toList());
        Map<UUID, List<AttachmentView>> files = attachments.findMetadataByMessageIds(found.stream().map(TicketMessage::getId).toList()).stream()
                .map(file -> AttachmentView.from(file, scanning)).collect(Collectors.groupingBy(AttachmentView::messageId));
        return found.stream().map(message -> new Entry(message,
                message.getAuthorType() == AuthorType.MANAGER ? names.get(message.getAuthorId()) : null,
                files.getOrDefault(message.getId(), List.of()))).toList();
    }

    private Map<UUID, String> names(List<UUID> ids) {
        return managers.findAllById(ids.stream().filter(Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(Manager::getId, Manager::getName));
    }

    private static void checkPage(int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw TicketException.invalid("Page must be nonnegative and size between 1 and 100");
    }
}
