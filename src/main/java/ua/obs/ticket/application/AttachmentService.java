package ua.obs.ticket.application;

import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import ua.obs.ticket.domain.TicketException;
import ua.obs.ticket.audit.TicketAudit;
import ua.obs.ticket.persistence.entity.*;
import ua.obs.ticket.persistence.repository.TicketAttachmentRepository;

@Service
@Transactional(readOnly = true)
public class AttachmentService {
    private static final long MAX_SIZE = 10 * 1024 * 1024;
    private static final int MAX_PER_MESSAGE = 10;
    private final TicketService tickets;
    private final TicketAttachmentRepository attachments;
    private final Clock clock;
    private final TicketAudit audit;
    private final AttachmentScanning scanning;

    public AttachmentService(TicketService tickets, TicketAttachmentRepository attachments, Clock clock, TicketAudit audit, AttachmentScanning scanning) {
        this.tickets = tickets;
        this.attachments = attachments;
        this.clock = clock;
        this.audit = audit;
        this.scanning = scanning;
    }

    @Transactional
    public AttachmentView uploadClient(UUID ticketId, UUID messageId, ClientCaller caller, MultipartFile file) {
        Ticket ticket = tickets.clientTicket(ticketId, caller, true);
        return upload(ticket, tickets.visibleMessage(ticketId, messageId, false), caller.userId(), false, caller.companyId(), file, null);
    }

    @Transactional
    public AttachmentView uploadManager(UUID ticketId, UUID messageId, UUID managerId, MultipartFile file) {
        return uploadManager(ticketId, messageId, managerId, file, null);
    }

    @Transactional
    public AttachmentView uploadManager(UUID ticketId, UUID messageId, UUID managerId, MultipartFile file, String idempotencyKey) {
        Ticket ticket = tickets.assignedTicket(ticketId, managerId);
        TicketMessage message = tickets.visibleMessage(ticketId, messageId, true);
        if (idempotencyKey != null) {
            // The ticket lock orders a repeated request after the first one.
            var repeated = attachments.findByMessageIdAndIdempotencyKey(messageId, idempotencyKey);
            if (repeated.isPresent()) return AttachmentView.from(repeated.get(), scanning);
        }
        return upload(ticket, message, managerId, true, ticket.getClientId(), file, idempotencyKey);
    }

    public List<AttachmentView> listClient(UUID ticketId, UUID messageId, ClientCaller caller) {
        tickets.clientTicket(ticketId, caller, false);
        tickets.visibleMessage(ticketId, messageId, false);
        return attachments.findMetadataByMessageId(messageId).stream().map(file -> AttachmentView.from(file, scanning)).toList();
    }

    public List<AttachmentView> listManager(UUID ticketId, UUID messageId, UUID managerId) {
        tickets.managerTicket(ticketId, managerId, false);
        tickets.visibleMessage(ticketId, messageId, true);
        return attachments.findMetadataByMessageId(messageId).stream().map(file -> AttachmentView.from(file, scanning)).toList();
    }

    public AttachmentDownload downloadClient(UUID ticketId, UUID attachmentId, ClientCaller caller) {
        tickets.clientTicket(ticketId, caller, false);
        TicketAttachment attachment = attachments.findByIdAndTicketId(attachmentId, ticketId).orElseThrow(TicketException::notFound);
        tickets.visibleMessage(ticketId, attachment.getMessageId(), false);
        return download(attachment);
    }

    public AttachmentDownload downloadManager(UUID ticketId, UUID attachmentId, UUID managerId) {
        tickets.managerTicket(ticketId, managerId, false);
        TicketAttachment attachment = attachments.findByIdAndTicketId(attachmentId, ticketId).orElseThrow(TicketException::notFound);
        return download(attachment);
    }

    private AttachmentView upload(Ticket ticket, TicketMessage message, UUID actor, boolean employee, UUID clientId, MultipartFile file, String idempotencyKey) {
        TicketService.requireActive(ticket);
        if (!message.getAuthorId().equals(actor)) throw TicketException.forbidden();
        if (file == null || file.isEmpty() || file.getSize() > MAX_SIZE) throw TicketException.invalid("Attachment must contain 1 to 10485760 bytes");
        if (attachments.countByMessageId(message.getId()) >= MAX_PER_MESSAGE) {
            throw TicketException.conflict("ATTACHMENT_LIMIT", "A message accepts at most 10 attachments");
        }
        byte[] bytes;
        try (var stream = file.getInputStream()) {
            bytes = stream.readNBytes((int) MAX_SIZE + 1);
        } catch (IOException e) {
            throw TicketException.invalid("Cannot read attachment");
        }
        if (bytes.length == 0 || bytes.length > MAX_SIZE) throw TicketException.invalid("Invalid attachment size");
        TicketAttachment attachment = new TicketAttachment();
        attachment.setTicketId(ticket.getId());
        attachment.setMessageId(message.getId());
        attachment.setUploaderId(actor);
        attachment.setIdempotencyKey(idempotencyKey);
        String name = file.getOriginalFilename() == null ? "attachment" : file.getOriginalFilename();
        name = name.replaceAll("[\\p{Cntrl}\\\\/<>:\"|?*]", "_").trim();
        if (name.isBlank()) name = "attachment";
        attachment.setFileName(name.substring(0, Math.min(255, name.length())));
        // Never serve a browser-executable MIME type supplied by an uploader.
        attachment.setContentType("application/octet-stream");
        attachment.setContent(bytes);
        attachment.setSizeBytes(bytes.length);
        attachment.setCreatedAt(clock.instant());
        attachments.saveAndFlush(attachment);
        tickets.save(ticket, "ticket.attachment.created", message.isInternalNote());
        audit.success(actor, employee, clientId, "TICKET_ATTACHMENT_CREATED", "CREATE", "TICKET_ATTACHMENT", attachment.getId(), null);
        return AttachmentView.from(attachment, scanning);
    }

    private AttachmentDownload download(TicketAttachment attachment) {
        scanning.requireAvailable(attachment.getScanState());
        return new AttachmentDownload(attachment.getFileName(), attachment.getContentType(), attachment.getContent());
    }
}
