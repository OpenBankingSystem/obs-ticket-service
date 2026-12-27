package ua.obs.ticket.transport;

import io.grpc.Grpc;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import java.net.URI;
import java.security.cert.X509Certificate;
import java.util.HashSet;
import java.util.Set;
import javax.net.ssl.SSLSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.grpc.server.GlobalServerInterceptor;
import org.springframework.stereotype.Component;
import ua.obs.ticket.api.v1.TicketBackofficeServiceGrpc;

/** The employee in a request is attribution from a trusted workload, never a credential. */
@Component
@GlobalServerInterceptor
@Order(-100)
final class BackofficeCallerGuard implements ServerInterceptor {
    private final Set<String> allowed;

    BackofficeCallerGuard(@Value("${ticket.backoffice-callers:}") Set<String> callers) {
        allowed = Set.copyOf(callers);
        for (String caller : allowed) {
            URI id = URI.create(caller);
            if (!"spiffe".equals(id.getScheme()) || id.getHost() == null || id.getUserInfo() != null || id.getPort() != -1
                    || id.getQuery() != null || id.getFragment() != null || id.getPath().isBlank())
                throw new IllegalArgumentException("Expected a SPIFFE workload URI in TICKET_BACKOFFICE_CALLERS");
        }
    }

    @Override
    public <Q, A> ServerCall.Listener<Q> interceptCall(ServerCall<Q, A> call, Metadata headers, ServerCallHandler<Q, A> next) {
        String peer = identity(call.getAttributes().get(Grpc.TRANSPORT_ATTR_SSL_SESSION));
        if (peer == null || !allowed.contains(peer)
                || !TicketBackofficeServiceGrpc.SERVICE_NAME.equals(call.getMethodDescriptor().getServiceName())) {
            call.close(Status.PERMISSION_DENIED.withDescription("WORKLOAD_ACCESS_REJECTED"), new Metadata());
            return new ServerCall.Listener<>() { };
        }
        return next.startCall(call, headers);
    }

    private static String identity(SSLSession session) {
        if (session == null) return null;
        try {
            var certificate = (X509Certificate) session.getPeerCertificates()[0];
            certificate.checkValidity();
            var names = certificate.getSubjectAlternativeNames();
            if (names == null) return null;
            Set<String> identities = new HashSet<>();
            for (var name : names) {
                if (Integer.valueOf(6).equals(name.getFirst()) && name.get(1) instanceof String uri && uri.startsWith("spiffe:"))
                    identities.add(uri);
            }
            return identities.size() == 1 ? identities.iterator().next() : null;
        } catch (Exception invalidPeer) {
            return null;
        }
    }
}
