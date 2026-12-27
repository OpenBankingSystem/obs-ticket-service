package ua.obs.ticket.audit;
import io.grpc.Context;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
/** A request-scoped deduplication marker, never a global or thread-reused actor. */
public final class AuditFailureState {
    public static final String RECORDED = "obs.audit.boundary-recorded";
    public static final String VERIFIED_CONTEXT = "obs.audit.verified-context";
    public static final Context.Key<AtomicBoolean> RPC_RECORDED = Context.key("obs-audit-recorded");
    private static final ThreadLocal<java.util.Deque<AtomicBoolean>> PROBES = new ThreadLocal<>();
    private AuditFailureState() { }
    public static Probe openProbe() {
        var probes = PROBES.get(); if (probes == null) { probes = new java.util.ArrayDeque<>(); PROBES.set(probes); }
        var committed = new AtomicBoolean(); probes.push(committed); return new Probe(committed);
    }
    public static final class Probe implements AutoCloseable {
        private final AtomicBoolean committed;
        private Probe(AtomicBoolean committed) { this.committed = committed; }
        public boolean committed() { return committed.get(); }
        @Override public void close() {
            var probes = PROBES.get(); if (probes != null) { probes.remove(committed); if (probes.isEmpty()) PROBES.remove(); }
        }
    }
    /** Capture the original request; completion can happen after its context is detached. */
    public static Runnable captureMarker() {
        var request = RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes ? attributes.getRequest() : null;
        AtomicBoolean rpc = RPC_RECORDED.get();
        var active = PROBES.get(); java.util.List<AtomicBoolean> probes = active == null ? java.util.List.of() : java.util.List.copyOf(active);
        return () -> {
            if (request != null) request.setAttribute(RECORDED, Boolean.TRUE);
            if (rpc != null) rpc.set(true);
            probes.forEach(value -> value.set(true));
        };
    }
    public static void markRecorded() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) attributes.getRequest().setAttribute(RECORDED, Boolean.TRUE);
        AtomicBoolean rpc = RPC_RECORDED.get(); if (rpc != null) rpc.set(true);
    }
}
