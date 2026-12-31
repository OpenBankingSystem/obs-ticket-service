package ua.obs.ticket.transport;

import com.google.protobuf.ByteString;
import com.google.protobuf.Timestamp;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import ua.obs.ticket.api.v1.*;
import ua.obs.ticket.application.AttachmentService;
import ua.obs.ticket.application.AttachmentView;
import ua.obs.ticket.application.BackofficeTickets;
import ua.obs.ticket.application.BankEmployee;
import ua.obs.ticket.application.TicketService;
import ua.obs.ticket.domain.AuthorType;
import ua.obs.ticket.domain.TicketException;
import ua.obs.ticket.domain.TicketStatus;
import ua.obs.ticket.web.dto.ReplyRequest;

/** {@link BackofficeCallerGuard} admits only the backoffice, which has already authorized the employee. */
@Service
public class TicketBackofficeEndpoint extends TicketBackofficeServiceGrpc.TicketBackofficeServiceImplBase {
    private static final Logger log = LoggerFactory.getLogger(TicketBackofficeEndpoint.class);
    private static final String STATE = "TICKET_STATE_";
    private final BackofficeTickets reads;
    private final TicketService tickets;
    private final AttachmentService attachments;

    public TicketBackofficeEndpoint(BackofficeTickets reads, TicketService tickets, AttachmentService attachments) {
        this.reads = reads;
        this.tickets = tickets;
        this.attachments = attachments;
    }

    @Override
    public void listTickets(ListTicketsRequest request, StreamObserver<ListTicketsResponse> observer) {
        respond(observer, () -> {
            var queue = switch (request.getQueue()) {
                case TICKET_QUEUE_ALL -> BackofficeTickets.Queue.ALL;
                case TICKET_QUEUE_UNASSIGNED -> BackofficeTickets.Queue.UNASSIGNED;
                case TICKET_QUEUE_MINE -> BackofficeTickets.Queue.MINE;
                default -> throw TicketException.invalid("Queue is required");
            };
            var filter = new BackofficeTickets.Filter(queue, request.hasState() ? status(request.getState()) : null,
                    request.hasQuery() ? request.getQuery() : null, request.hasClientId() ? id(request.getClientId()) : null);
            var page = reads.list(employee(request.getEmployee()).id(), filter, request.getPage(), request.getSize());
            return ListTicketsResponse.newBuilder().setTotal(page.getTotalElements())
                    .addAllTickets(page.map(TicketBackofficeEndpoint::ticket)).build();
        });
    }

    @Override
    public void readThread(ReadThreadRequest request, StreamObserver<TicketThread> observer) {
        respond(observer, () -> {
            employee(request.getEmployee());
            var thread = reads.thread(id(request.getTicketId()), request.getPage(), request.getSize());
            return TicketThread.newBuilder().setTicket(ticket(thread.ticket())).setTotalMessages(thread.total())
                    .addAllMessages(thread.messages().stream().map(TicketBackofficeEndpoint::message).toList()).build();
        });
    }

    @Override
    public void claimTicket(ClaimTicketRequest request, StreamObserver<Ticket> observer) {
        respond(observer, () -> {
            UUID ticketId = id(request.getTicketId());
            tickets.claim(ticketId, employee(request.getEmployee()), request.getTakeOver());
            return ticket(reads.summary(ticketId));
        });
    }

    @Override
    public void addMessage(AddMessageRequest request, StreamObserver<TicketMessage> observer) {
        respond(observer, () -> {
            UUID ticketId = id(request.getTicketId());
            UUID author = employee(request.getEmployee()).id();
            String key = key(request.getIdempotencyKey());
            var added = request.getInternalNote() ? tickets.note(ticketId, author, request.getContent(), key)
                    : tickets.replyManager(ticketId, author, new ReplyRequest(request.getContent(), null), key);
            return message(reads.message(ticketId, added.id()));
        });
    }

    @Override
    public void finishTicket(FinishTicketRequest request, StreamObserver<Ticket> observer) {
        respond(observer, () -> {
            UUID ticketId = id(request.getTicketId());
            UUID actor = employee(request.getEmployee()).id();
            if (request.getRejected()) tickets.reject(ticketId, actor, request.getComment());
            else tickets.resolve(ticketId, actor, request.getComment());
            return ticket(reads.summary(ticketId));
        });
    }

    @Override
    public void uploadAttachment(UploadAttachmentRequest request, StreamObserver<TicketAttachment> observer) {
        respond(observer, () -> attachment(attachments.uploadManager(id(request.getTicketId()), id(request.getMessageId()),
                employee(request.getEmployee()).id(), new UploadedBytes(request.getFileName(), request.getContent().toByteArray()),
                key(request.getIdempotencyKey()))));
    }

    @Override
    public void downloadAttachment(DownloadAttachmentRequest request, StreamObserver<AttachmentFile> observer) {
        respond(observer, () -> {
            employee(request.getEmployee());
            var file = reads.download(id(request.getTicketId()), id(request.getAttachmentId()));
            return AttachmentFile.newBuilder().setFileName(file.fileName()).setContent(ByteString.copyFrom(file.content())).build();
        });
    }

    private static <T> void respond(StreamObserver<T> observer, Supplier<T> action) {
        T answer;
        try {
            answer = action.get();
        } catch (TicketException problem) {
            // PERMISSION_DENIED is reserved for the workload; a colleague's ticket is a state the employee can change.
            Status status = switch (problem.status()) {
                case BAD_REQUEST -> Status.INVALID_ARGUMENT;
                case NOT_FOUND -> Status.NOT_FOUND;
                default -> Status.FAILED_PRECONDITION;
            };
            observer.onError(status.withDescription(problem.code()).asRuntimeException());
            return;
        } catch (DataIntegrityViolationException conflict) {
            observer.onError(Status.ABORTED.withDescription("PERSISTENCE_CONFLICT").asRuntimeException());
            return;
        } catch (DataAccessException failure) {
            log.error("Ticket storage failed", failure);
            observer.onError(Status.UNAVAILABLE.withDescription("PERSISTENCE_UNAVAILABLE").asRuntimeException());
            return;
        } catch (RuntimeException failure) {
            log.error("Unexpected backoffice ticket error", failure);
            observer.onError(Status.INTERNAL.withDescription("INTERNAL_ERROR").asRuntimeException());
            return;
        }
        observer.onNext(answer);
        observer.onCompleted();
    }

    private static BankEmployee employee(Employee employee) {
        return new BankEmployee(id(employee.getEmployeeId()), employee.getName(), employee.getEmail());
    }

    private static UUID id(String value) {
        try {
            UUID id = UUID.fromString(value);
            if (id.toString().equals(value)) return id;
        } catch (IllegalArgumentException malformed) {
            // Reported below together with non-canonical text.
        }
        throw TicketException.invalid("Invalid identifier");
    }

    private static String key(String value) {
        if (!value.matches("[A-Za-z0-9._:-]{1,100}")) throw TicketException.invalid("Invalid idempotency key");
        return value;
    }

    private static TicketStatus status(TicketState state) {
        if (state == TicketState.TICKET_STATE_UNSPECIFIED || state == TicketState.UNRECOGNIZED) throw TicketException.invalid("Unknown state");
        return TicketStatus.valueOf(state.name().substring(STATE.length()));
    }

    private static Ticket ticket(BackofficeTickets.Summary summary) {
        var ticket = summary.ticket();
        var view = Ticket.newBuilder().setTicketId(ticket.getId().toString()).setUserId(ticket.getUserId().toString())
                .setState(TicketState.valueOf(STATE + ticket.getStatus())).setType(ticket.getMessageType().name())
                .setPriority(ticket.getPriority().name()).setTopic(ticket.getTopicCode()).setTopicName(summary.topicName())
                .setTitle(ticket.getTitle()).setGroupName(summary.groupName()).setCreatedAt(time(ticket.getCreatedAt()))
                .setUpdatedAt(time(ticket.getUpdatedAt())).setAwaitingReply(summary.awaitingReply()).setVersion(ticket.getVersion());
        if (ticket.getClientId() != null) view.setClientId(ticket.getClientId().toString());
        if (ticket.getAssignedManagerId() != null) view.setAssignedEmployeeId(ticket.getAssignedManagerId().toString());
        if (summary.employeeName() != null) view.setAssignedEmployeeName(summary.employeeName());
        if (ticket.getSatisfactionRating() != null) view.setSatisfactionRating(ticket.getSatisfactionRating());
        if (ticket.getUserFeedback() != null) view.setCustomerFeedback(ticket.getUserFeedback());
        return view.build();
    }

    private static TicketMessage message(BackofficeTickets.Entry entry) {
        var message = entry.message();
        var view = TicketMessage.newBuilder().setMessageId(message.getId().toString())
                .setFromCustomer(message.getAuthorType() == AuthorType.USER).setAuthorId(message.getAuthorId().toString())
                .setContent(message.getContent()).setInternalNote(message.isInternalNote()).setCreatedAt(time(message.getCreatedAt()))
                .addAllAttachments(entry.attachments().stream().map(TicketBackofficeEndpoint::attachment).toList());
        if (entry.employeeName() != null) view.setAuthorName(entry.employeeName());
        return view.build();
    }

    private static TicketAttachment attachment(AttachmentView file) {
        return TicketAttachment.newBuilder().setAttachmentId(file.id().toString()).setFileName(file.fileName()).setSizeBytes(file.sizeBytes())
                .setStatus(AttachmentStatus.valueOf("ATTACHMENT_STATUS_" + file.status())).build();
    }

    private static Timestamp time(Instant value) {
        return Timestamp.newBuilder().setSeconds(value.getEpochSecond()).setNanos(value.getNano()).build();
    }
}
