package ua.obs.ticket.security;

import java.util.UUID;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.oauth2.jwt.Jwt;

public final class JwtIdentity {
    private JwtIdentity() {
    }

    public static UUID subject(Jwt jwt) {
        if (jwt == null || !TicketJwtValidator.isUuid(jwt.getSubject())) {
            throw new AuthenticationCredentialsNotFoundException("Invalid authentication");
        }
        return UUID.fromString(jwt.getSubject());
    }

    /** A canonical UUID claim such as profile_id, or null when absent or malformed. */
    public static UUID claim(Jwt jwt, String name) {
        String value = jwt == null ? null : jwt.getClaimAsString(name);
        return TicketJwtValidator.isUuid(value) ? UUID.fromString(value) : null;
    }
}
