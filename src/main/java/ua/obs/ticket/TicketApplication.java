package ua.obs.ticket;

import java.time.Clock;
import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import ua.obs.tls.HybridTls;

// These would demand a customer Bearer token on gRPC, where the caller is a workload checked by BackofficeCallerGuard.
@SpringBootApplication(excludeName = {
        "org.springframework.boot.grpc.server.autoconfigure.security.GrpcSecurityAutoConfiguration",
        "org.springframework.boot.grpc.server.autoconfigure.security.OAuth2ResourceServerAutoConfiguration"})
public class TicketApplication {
    public static void main(String[] args) {
        HybridTls.require();
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(TicketApplication.class, args);
    }

    @Bean
    Clock clock() { return Clock.systemUTC(); }
}
