package ua.obs.ticket.security;

import io.grpc.ManagedChannel;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import java.io.File;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import ua.obs.ticket.integration.accesswire.CheckProfilePermissionRequest;
import ua.obs.ticket.integration.accesswire.CorporateProfileAccessServiceGrpc;
import ua.obs.ticket.application.ClientCaller;
import ua.obs.ticket.application.MessagePermissions;
import ua.obs.ticket.domain.TicketException;

/**
 * CheckProfilePermission over mTLS for each client request, with user, profile and company from the verified token.
 * A token without corporate context is refused: correspondence always belongs to a company.
 */
final class AccessMessagePermissions implements MessagePermissions, DisposableBean {
    private final ManagedChannel channel;
    private final CorporateProfileAccessServiceGrpc.CorporateProfileAccessServiceBlockingStub access;

    AccessMessagePermissions(String target, String certificate, String privateKey, String ca) throws Exception {
        var tls = GrpcSslContexts.forClient().trustManager(new File(ca)).keyManager(new File(certificate), new File(privateKey)).build();
        this.channel = NettyChannelBuilder.forTarget(target).sslContext(tls).maxInboundMessageSize(16384).build();
        this.access = CorporateProfileAccessServiceGrpc.newBlockingStub(channel);
    }

    AccessMessagePermissions(CorporateProfileAccessServiceGrpc.CorporateProfileAccessServiceBlockingStub access) {
        this.channel = null;
        this.access = access;
    }

    @Override public ClientCaller reader(Jwt principal) {
        return require(principal, "MESSAGES_READ", "READ");
    }

    @Override public ClientCaller sender(Jwt principal) {
        return require(principal, "MESSAGES_SEND", "SEND");
    }

    private ClientCaller require(Jwt principal, String feature, String action) {
        UUID user = JwtIdentity.subject(principal);
        UUID profile = JwtIdentity.claim(principal, "profile_id");
        UUID company = JwtIdentity.claim(principal, "legal_entity_id");
        if (profile == null || company == null)
            throw new TicketException(HttpStatus.FORBIDDEN, "CORPORATE_CONTEXT_REQUIRED", "Corporate context required");
        boolean allowed;
        try {
            allowed = access.withDeadlineAfter(1500, TimeUnit.MILLISECONDS).checkProfilePermission(CheckProfilePermissionRequest.newBuilder()
                    .setUserId(user.toString()).setProfileId(profile.toString()).setLegalEntityId(company.toString())
                    .setFeatureCode(feature).setAction(action).build()).getAllowed();
        } catch (StatusRuntimeException unavailable) {
            throw new TicketException(HttpStatus.SERVICE_UNAVAILABLE, "ACCESS_UNAVAILABLE", "Permission service unavailable");
        }
        if (!allowed) throw new TicketException(HttpStatus.FORBIDDEN, "MESSAGES_PERMISSION_DENIED", "Access denied");
        return new ClientCaller(user, company);
    }

    @Override public void destroy() {
        if (channel != null) channel.shutdownNow();
    }
}
