package ua.obs.ticket.security;

import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import jakarta.annotation.PreDestroy;
import java.io.File;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;
import ua.obs.ticket.integration.authwire.AccessContextServiceGrpc;
import ua.obs.ticket.integration.authwire.ResolveAccessContextRequest;
import ua.obs.ticket.integration.authwire.ResolveAccessContextResponse;
import ua.obs.ticket.integration.accesswire.CorporateProfileAccessServiceGrpc;
import ua.obs.ticket.integration.accesswire.ResolveProfileAccessRequest;
import ua.obs.ticket.integration.accesswire.ResolveProfileAccessResponse;

/** Resolves each corporate token against live Auth and membership state over mTLS. */
@Component("ticketJwtDecoder")
@ConditionalOnProperty(name = "ticket.authentication.mode", havingValue = "auth-context")
public final class AuthContextJwtDecoder implements JwtDecoder {
    private final ManagedChannel authChannel;
    private final ManagedChannel accessChannel;
    private final AccessContextServiceGrpc.AccessContextServiceBlockingStub auth;
    private final CorporateProfileAccessServiceGrpc.CorporateProfileAccessServiceBlockingStub access;

    public AuthContextJwtDecoder(@Value("${ticket.dependencies.auth}") String authTarget,
            @Value("${ticket.dependencies.access}") String accessTarget,
            @Value("${ticket.dependencies.certificate}") String certificate,
            @Value("${ticket.dependencies.private-key}") String privateKey,
            @Value("${ticket.dependencies.ca}") String ca) throws Exception {
        for (String value : new String[]{authTarget, accessTarget, certificate, privateKey, ca}) {
            if (value == null || value.isBlank()) throw new IllegalArgumentException("Auth-context mode requires Auth, Access and all mTLS material");
        }
        var tls = GrpcSslContexts.forClient().trustManager(new File(ca))
                .keyManager(new File(certificate), new File(privateKey)).build();
        authChannel = NettyChannelBuilder.forTarget(authTarget).sslContext(tls).maxInboundMessageSize(16384).build();
        accessChannel = NettyChannelBuilder.forTarget(accessTarget).sslContext(tls).maxInboundMessageSize(16384).build();
        auth = AccessContextServiceGrpc.newBlockingStub(authChannel);
        access = CorporateProfileAccessServiceGrpc.newBlockingStub(accessChannel);
    }

    @Override
    public Jwt decode(String token) throws JwtException {
        if (token == null || token.isBlank() || token.length() > 8192 || token.chars().anyMatch(Character::isWhitespace))
            throw new BadJwtException("Invalid access token");
        ResolveAccessContextResponse context;
        try {
            context = auth.withDeadlineAfter(1500, TimeUnit.MILLISECONDS).resolveAccessContext(
                    ResolveAccessContextRequest.newBuilder().setAccessToken(token)
                            .setExpectedAudience("obs-corporate-api").build());
        } catch (StatusRuntimeException exception) {
            if (exception.getStatus().getCode() == Status.Code.UNAUTHENTICATED)
                throw new BadJwtException("Invalid access context");
            throw new JwtException("Authentication service unavailable");
        }
        validateContext(context);
        try {
            var membership = access.withDeadlineAfter(1500, TimeUnit.MILLISECONDS).resolveProfileAccess(
                    ResolveProfileAccessRequest.newBuilder().setUserId(context.getUserId())
                            .setProfileId(context.getProfileId()).build());
            return principal(token, context, membership);
        } catch (StatusRuntimeException exception) {
            throw new JwtException("Membership service unavailable");
        }
    }

    static Jwt principal(String token, ResolveAccessContextResponse context, ResolveProfileAccessResponse membership) {
        validateContext(context);
        if (!membership.getAllowed() || !context.getUserId().equals(membership.getUserId())
                || !context.getProfileId().equals(membership.getProfileId())
                || !context.getLegalEntityId().equals(membership.getLegalEntityId()))
            throw new MembershipDeniedException();
        var now = Instant.now();
        // The Jwt object adapts the authoritative resolved identity to the existing
        // resource-server principal. Client-provided scopes never grant bank access.
        return Jwt.withTokenValue(token).header("typ", "auth-context").subject(context.getUserId())
                .issuedAt(now).expiresAt(now.plusSeconds(30)).claim("scope", "ticket.client")
                .claim("session_id", context.getSessionId())
                .claim("profile_id", context.getProfileId()).claim("legal_entity_id", context.getLegalEntityId()).build();
    }

    private static void validateContext(ResolveAccessContextResponse context) {
        try {
            for (String value : new String[]{context.getUserId(), context.getSessionId(), context.getProfileId(), context.getLegalEntityId()}) {
                UUID id = UUID.fromString(value);
                if (id.version() != 7 || id.variant() != 2 || !id.toString().equals(value)) throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException exception) {
            throw new JwtException("Invalid Auth response");
        }
    }

    static final class MembershipDeniedException extends BadJwtException {
        MembershipDeniedException() { super("Corporate membership denied"); }
    }

    @PreDestroy
    public void close() {
        authChannel.shutdownNow();
        accessChannel.shutdownNow();
    }
}
