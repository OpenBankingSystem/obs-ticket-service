package ua.obs.ticket;

import java.time.Clock;
import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import ua.obs.tls.HybridTls;

@SpringBootApplication
public class TicketApplication {
    public static void main(String[] args) {
        HybridTls.require();
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(TicketApplication.class, args);
    }

    @Bean
    Clock clock() { return Clock.systemUTC(); }
}
