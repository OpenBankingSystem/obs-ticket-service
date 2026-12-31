package ua.obs.ticket.application;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ua.obs.ticket.audit.AuditContext;
import ua.obs.ticket.audit.AuditTrail;
import ua.obs.ticket.domain.AttachmentStatus;
import ua.obs.ticket.domain.ScanState;
import ua.obs.ticket.domain.TicketException;
import ua.obs.ticket.persistence.repository.AttachmentScans;

/** Keeps every file in quarantine until the antivirus has passed it. When the antivirus is down, files wait. */
@Service
public class AttachmentScanning {
    private static final Logger LOG = LoggerFactory.getLogger(AttachmentScanning.class);
    private static final Duration LEASE = Duration.ofMinutes(2);
    private final AttachmentScans scans;
    private final VirusScanner scanner;
    private final TicketService tickets;
    private final AuditTrail audit;
    private final TransactionTemplate tx;
    private final Clock clock;

    public AttachmentScanning(AttachmentScans scans, VirusScanner scanner, TicketService tickets, AuditTrail audit, PlatformTransactionManager transactions, Clock clock) {
        this.scans = scans; this.scanner = scanner; this.tickets = tickets; this.audit = audit; this.tx = new TransactionTemplate(transactions); this.clock = clock;
    }

    public AttachmentStatus status(ScanState state) {
        return switch (state) {
            case CLEAN -> AttachmentStatus.AVAILABLE;
            case INFECTED -> AttachmentStatus.BLOCKED;
            case PENDING -> scanner.enabled() ? AttachmentStatus.CHECKING : AttachmentStatus.AVAILABLE;
        };
    }
    /** Also for the employee who uploaded the file and for bank staff. */
    void requireAvailable(ScanState state) {
        switch (status(state)) {
            case AVAILABLE -> { }
            case CHECKING -> throw TicketException.conflict("ATTACHMENT_BEING_CHECKED", "The file is being checked for malware");
            case BLOCKED -> throw TicketException.conflict("ATTACHMENT_BLOCKED", "Malware was found in the file");
        }
    }

    /** Checks one file, outside any transaction. False when nothing was due. */
    public boolean scanNext() {
        if (!scanner.enabled()) return false;
        var claimed = tx.execute(status -> scans.claim(clock.instant(), clock.instant().plus(LEASE)).orElse(null));
        if (claimed == null) return false;
        String finding;
        try { finding = scanner.scan(claimed.content()); }
        catch (IOException | RuntimeException failure) {
            LOG.warn("Attachment {} is not checked yet: {}", claimed.id(), failure.getMessage());
            var next = clock.instant().plusSeconds(Math.min(300, 5L << Math.min(6, claimed.attempts() - 1)));
            tx.executeWithoutResult(status -> scans.postpone(claimed.id(), next));
            return true;
        }
        tx.executeWithoutResult(status -> finish(claimed, finding));
        return true;
    }
    private void finish(AttachmentScans.Claimed file, String finding) {
        // The upload locks in the same order: the ticket, then the file.
        var ticket = tickets.locked(file.ticketId());
        if (!scans.finish(file.id(), finding)) return;
        // Open screens show the new state. Files from before scanning was introduced are checked silently.
        if (file.createdAt().isAfter(clock.instant().minus(Duration.ofHours(1)))) tickets.save(ticket, "ticket.attachment.created", file.internalNote());
        if (finding == null) return;
        LOG.warn("Malware {} found in attachment {} of ticket {}", finding.replaceAll("[^A-Za-z0-9._:/-]", "_"), file.id(), file.ticketId());
        var context = AuditContext.system("ticket-attachment-scanner");
        audit.outcome(ticket.getClientId() == null ? context : context.withClient(ticket.getClientId()), "TICKET_ATTACHMENT_BLOCKED", "UPDATE", "TICKET_ATTACHMENT", file.id().toString(), null,
                "DENIED", "MALWARE_FOUND");
    }
}
