package ua.obs.ticket.audit;

import java.util.UUID;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/** Only identity fields are retained; ticket text and uploaded content never enter audit. */
@Component
public class TicketAudit {
    private final AuditTrail trail;
    public TicketAudit(AuditTrail trail) { this.trail = trail; }
    public AuditContext context(UUID actor, boolean employee) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt) {
            UUID subject = UUID.fromString(jwt.getSubject());
            boolean bank = authentication.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("SCOPE_ticket.manager") || a.getAuthority().equals("SCOPE_ticket.admin"));
            UUID session = uuid(jwt.getClaimAsString("session_id"));
            return bank ? AuditContext.employee(subject, session)
                    : AuditContext.customer(subject, uuid(jwt.getClaimAsString("profile_id")), uuid(jwt.getClaimAsString("legal_entity_id")), session, "WEB");
        }
        // Application use cases accept an already resolved actor ID, not a submitted request actor.
        if (actor != null) return employee ? AuditContext.employee(actor, null) : AuditContext.customer(actor, null, null, null, "WEB");
        return AuditContext.anonymous("BACKOFFICE");
    }
    public void success(UUID actor, boolean employee, String action, String operation, String resource, UUID id, Long revision) {
        trail.success(context(actor, employee), action, operation, resource, id.toString(), revision);
    }
    public void success(UUID actor, boolean employee, UUID clientId, String action, String operation, String resource, UUID id, Long revision) {
        AuditContext context = context(actor, employee);
        if (clientId != null) context = context.withClient(clientId);
        trail.success(context, action, operation, resource, id.toString(), revision);
    }
    public void failure(AuditContext context, String action, String operation, String resource, String id, String reason, boolean denied) {
        trail.failure(context, action, operation, resource, id, reason, denied);
    }
    private static UUID uuid(String value) { return value == null || value.isBlank() ? null : UUID.fromString(value); }
}
