package ua.obs.ticket.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtException;
import ua.obs.ticket.integration.authwire.ResolveAccessContextResponse;
import ua.obs.ticket.integration.accesswire.ResolveProfileAccessResponse;

class AuthContextJwtDecoderTest {
    private final ResolveAccessContextResponse context = ResolveAccessContextResponse.newBuilder()
            .setUserId("01991df1-1000-7000-8000-000000000001")
            .setSessionId("01991df1-1000-7000-8000-000000000002")
            .setProfileId("01991df1-1000-7000-8000-000000000003")
            .setLegalEntityId("01991df1-1000-7000-8000-000000000004").build();

    @Test
    void validatedCorporateContextOnlyGrantsClientScope() {
        var jwt = AuthContextJwtDecoder.principal("corporate-token", context, membership());
        assertThat(jwt.getHeaders()).containsEntry("typ", "auth-context").doesNotContainKey("alg");
        assertThat(jwt.getSubject()).isEqualTo(context.getUserId());
        assertThat(jwt.getClaimAsString("scope")).isEqualTo("ticket.client");
        assertThat(jwt.getClaimAsString("legal_entity_id")).isEqualTo(context.getLegalEntityId());
    }

    @Test
    void blockedMembershipAndMismatchedCompanyCannotAuthenticate() {
        assertThatThrownBy(() -> AuthContextJwtDecoder.principal("token", context,
                membership().toBuilder().setAllowed(false).build())).isInstanceOf(BadJwtException.class);
        assertThatThrownBy(() -> AuthContextJwtDecoder.principal("token", context,
                membership().toBuilder().setLegalEntityId("01991df1-1000-7000-8000-000000000005").build()))
                .isInstanceOf(BadJwtException.class);
    }

    @Test
    void malformedAuthoritativeIdentityFailsClosed() {
        assertThatThrownBy(() -> AuthContextJwtDecoder.principal("token",
                context.toBuilder().setUserId("not-an-id").build(), membership()))
                .isInstanceOf(JwtException.class);
    }

    private ResolveProfileAccessResponse membership() {
        return ResolveProfileAccessResponse.newBuilder().setAllowed(true).setUserId(context.getUserId())
                .setProfileId(context.getProfileId()).setLegalEntityId(context.getLegalEntityId()).build();
    }
}
