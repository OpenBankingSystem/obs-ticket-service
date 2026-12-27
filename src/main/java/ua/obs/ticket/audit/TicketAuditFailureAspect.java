package ua.obs.ticket.audit;

import java.util.Map;
import java.util.UUID;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import ua.obs.ticket.domain.TicketException;
import ua.obs.ticket.application.BankEmployee;
import ua.obs.ticket.application.ClientCaller;

/** Outside the transaction advisor: failed calls are recorded after business rollback. */
@Aspect @Component @Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class TicketAuditFailureAspect {
    private final TicketAudit audit;
    public TicketAuditFailureAspect(TicketAudit audit) { this.audit = audit; }
    @Around("execution(public * ua.obs.ticket.application.TicketService.*(..)) || execution(public * ua.obs.ticket.application.AttachmentService.*(..)) || execution(public * ua.obs.ticket.application.TicketAdministration.*(..))")
    public Object record(ProceedingJoinPoint call) throws Throwable {
        String method = ((MethodSignature) call.getSignature()).getMethod().getName();
        String descriptor = ACTIONS.get(method);
        if (descriptor == null) return call.proceed();
        String[] fields = descriptor.split(":");
        Object[] args = call.getArgs();
        boolean bank = !method.equals("create") && !method.equals("close") && !method.equals("replyClient") && !method.equals("uploadClient");
        ClientCaller client = switch (method) {
            case "create" -> (ClientCaller) args[0];
            case "close", "replyClient" -> (ClientCaller) args[1];
            case "uploadClient" -> (ClientCaller) args[2];
            default -> null;
        };
        UUID actor = client != null ? client.userId() : switch (method) {
            case "claim", "markRead", "reassign", "resolve", "reject", "replyManager", "note" -> args[1] instanceof BankEmployee employee ? employee.id() : (UUID) args[1];
            case "uploadManager" -> (UUID) args[2];
            default -> null;
        };
        AuditContext context = audit.context(actor, bank);
        if (client != null) context = context.withClient(client.companyId());
        String id = fields[2].equals("TICKET") && args.length > 0 && args[0] instanceof UUID uuid && !method.equals("create") ? uuid.toString() : null;
        var probe = AuditFailureState.openProbe();
        try { return call.proceed(); }
        catch (Throwable failure) {
            if (probe.committed()) throw failure;
            if (failure instanceof org.springframework.transaction.TransactionSystemException || failure instanceof org.springframework.transaction.HeuristicCompletionException) { AuditFailureState.markRecorded(); throw failure; }
            String code = failure instanceof TicketException problem ? problem.code() : "TICKET_OPERATION_FAILED";
            boolean denied = failure instanceof TicketException problem && problem.status().value() < 500;
            audit.failure(context, fields[0], fields[1], fields[2], id, code, denied);
            throw failure;
        } finally { probe.close(); }
    }
    private static final Map<String,String> ACTIONS = Map.ofEntries(
        Map.entry("create", "TICKET_CREATED:CREATE:TICKET"), Map.entry("claim", "TICKET_CLAIMED:UPDATE:TICKET"),
        Map.entry("markRead", "TICKET_READ_STATE_CHANGED:UPDATE:TICKET"), Map.entry("reassign", "TICKET_REASSIGNED:UPDATE:TICKET"),
        Map.entry("resolve", "TICKET_RESOLVED:UPDATE:TICKET"), Map.entry("reject", "TICKET_REJECTED:UPDATE:TICKET"), Map.entry("close", "TICKET_CLOSED:UPDATE:TICKET"),
        Map.entry("replyClient", "TICKET_MESSAGE_CREATED:CREATE:TICKET_MESSAGE"), Map.entry("replyManager", "TICKET_MESSAGE_CREATED:CREATE:TICKET_MESSAGE"),
        Map.entry("note", "TICKET_NOTE_CREATED:CREATE:TICKET_MESSAGE"), Map.entry("uploadClient", "TICKET_ATTACHMENT_CREATED:CREATE:TICKET_ATTACHMENT"),
        Map.entry("uploadManager", "TICKET_ATTACHMENT_CREATED:CREATE:TICKET_ATTACHMENT"), Map.entry("createGroup", "TICKET_GROUP_CREATED:CREATE:TICKET_GROUP"),
        Map.entry("updateGroup", "TICKET_GROUP_UPDATED:UPDATE:TICKET_GROUP"), Map.entry("createTopic", "TICKET_TOPIC_CREATED:CREATE:TICKET_TOPIC"),
        Map.entry("updateTopic", "TICKET_TOPIC_UPDATED:UPDATE:TICKET_TOPIC"), Map.entry("upsertRouting", "TICKET_ROUTING_UPDATED:UPDATE:TICKET_ROUTING"),
        Map.entry("syncManager", "TICKET_MANAGER_UPDATED:UPDATE:TICKET_MANAGER"));
}
