package ua.obs.ticket.realtime;

import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "ticket.realtime", name = "enabled", havingValue = "true")
public class RealtimeConfiguration {
    @Bean(destroyMethod = "close")
    GrpcEventPublisher eventPublisher(@Value("${ticket.realtime.target}") String target,
                                     @Value("${ticket.realtime.tls.certificate}") String certificate,
                                     @Value("${ticket.realtime.tls.private-key}") String privateKey,
                                     @Value("${ticket.realtime.tls.ca}") String ca) throws javax.net.ssl.SSLException {
        return new GrpcEventPublisher(target, certificate, privateKey, ca);
    }

    @Bean
    TicketOutboxWorker ticketOutboxWorker(TicketEventRows outbox, PlatformTransactionManager transactions,
                                         EventPublisher publisher, Clock clock) {
        return new TicketOutboxWorker(outbox, transactions, publisher, clock);
    }
}
