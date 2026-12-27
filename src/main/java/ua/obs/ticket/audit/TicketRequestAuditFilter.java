package ua.obs.ticket.audit;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.filter.OncePerRequestFilter;
/** Retains only the verified actor fields for an outer refusal boundary after Security clears its context. */
public final class TicketRequestAuditFilter extends OncePerRequestFilter {
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain) throws IOException,ServletException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt) {
            boolean bank = authentication.getAuthorities().stream().anyMatch(authority -> authority.getAuthority().equals("SCOPE_ticket.manager") || authority.getAuthority().equals("SCOPE_ticket.admin"));
            try {
                AuditContext context = bank ? AuditContext.employee(UUID.fromString(jwt.getSubject()), uuid(jwt.getClaimAsString("session_id")))
                    : AuditContext.customer(UUID.fromString(jwt.getSubject()), uuid(jwt.getClaimAsString("profile_id")), uuid(jwt.getClaimAsString("legal_entity_id")), uuid(jwt.getClaimAsString("session_id")), "WEB");
                request.setAttribute(AuditFailureState.VERIFIED_CONTEXT,context);
            } catch (IllegalArgumentException malformedClaims) {
                // Do not attribute a malformed principal; the existing identity validator rejects the call.
            }
        }
        chain.doFilter(request,response);
    }
    private static UUID uuid(String value) { return value == null || value.isBlank() ? null : UUID.fromString(value); }
}
