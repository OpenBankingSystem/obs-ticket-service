package ua.obs.ticket.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.grpc.Status;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.oauth2.jwt.Jwt;
import ua.obs.ticket.application.ClientCaller;
import ua.obs.ticket.application.MessagePermissions;
import ua.obs.ticket.domain.TicketException;
import ua.obs.ticket.integration.accesswire.CheckProfilePermissionRequest;
import ua.obs.ticket.integration.accesswire.CheckProfilePermissionResponse;
import ua.obs.ticket.integration.accesswire.CorporateProfileAccessServiceGrpc;

class AccessMessagePermissionsTest {
    private static final UUID USER = UUID.fromString("01900000-0000-7000-8000-000000000001");
    private static final UUID PROFILE = UUID.fromString("01900000-0000-7000-8000-000000000045");
    private static final UUID COMPANY = UUID.fromString("01900000-0000-7000-8000-000000000011");
    private final CorporateProfileAccessServiceGrpc.CorporateProfileAccessServiceBlockingStub access =
            mock(CorporateProfileAccessServiceGrpc.CorporateProfileAccessServiceBlockingStub.class);
    private final AccessMessagePermissions permissions = new AccessMessagePermissions(access);

    @Test void asksAccessForTheExactRightWithIdentityFromTheVerifiedToken() {
        when(access.withDeadlineAfter(anyLong(), any())).thenReturn(access);
        when(access.checkProfilePermission(any())).thenReturn(CheckProfilePermissionResponse.newBuilder().setAllowed(true).build());
        assertThat(permissions.reader(token(true))).isEqualTo(new ClientCaller(USER, COMPANY));
        assertThat(permissions.sender(token(true))).isEqualTo(new ClientCaller(USER, COMPANY));
        var asked = ArgumentCaptor.forClass(CheckProfilePermissionRequest.class);
        verify(access, org.mockito.Mockito.times(2)).checkProfilePermission(asked.capture());
        assertThat(asked.getAllValues()).extracting(CheckProfilePermissionRequest::getFeatureCode).containsExactly("MESSAGES_READ", "MESSAGES_SEND");
        assertThat(asked.getAllValues()).extracting(CheckProfilePermissionRequest::getAction).containsExactly("READ", "SEND");
        assertThat(asked.getAllValues()).allSatisfy(request -> {
            assertThat(request.getUserId()).isEqualTo(USER.toString());
            assertThat(request.getProfileId()).isEqualTo(PROFILE.toString());
            assertThat(request.getLegalEntityId()).isEqualTo(COMPANY.toString());
        });
    }

    @Test void refusesWithoutCorporateContextOrPermissionAndFailsClosedWhenAccessIsDown() {
        refused(() -> permissions.reader(token(false)), 403, "CORPORATE_CONTEXT_REQUIRED");
        verifyNoInteractions(access);
        when(access.withDeadlineAfter(anyLong(), any())).thenReturn(access);
        when(access.checkProfilePermission(any())).thenReturn(CheckProfilePermissionResponse.getDefaultInstance());
        refused(() -> permissions.sender(token(true)), 403, "MESSAGES_PERMISSION_DENIED");
        when(access.checkProfilePermission(any())).thenThrow(Status.UNAVAILABLE.asRuntimeException());
        refused(() -> permissions.reader(token(true)), 503, "ACCESS_UNAVAILABLE");
        refused(() -> MessagePermissions.unavailable().reader(token(true)), 503, "ACCESS_UNAVAILABLE");
    }

    private static Jwt token(boolean corporate) {
        var token = Jwt.withTokenValue("token").header("alg", "RS256").subject(USER.toString())
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(30));
        if (corporate) token.claim("profile_id", PROFILE.toString()).claim("legal_entity_id", COMPANY.toString());
        else token.claim("scope", "ticket.client");
        return token.build();
    }

    private static void refused(Runnable action, int status, String code) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(TicketException.class, problem -> {
            assertThat(problem.status().value()).isEqualTo(status);
            assertThat(problem.code()).isEqualTo(code);
        });
    }
}
