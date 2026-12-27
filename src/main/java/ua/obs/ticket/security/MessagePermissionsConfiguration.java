package ua.obs.ticket.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ua.obs.ticket.application.MessagePermissions;

/** Uses the same Access address and mTLS material as the auth-context decoder; missing configuration fails closed. */
@Configuration(proxyBeanMethods = false)
class MessagePermissionsConfiguration {
    @Bean MessagePermissions messagePermissions(@Value("${ticket.dependencies.access:}") String access,
            @Value("${ticket.dependencies.certificate:}") String certificate, @Value("${ticket.dependencies.private-key:}") String privateKey,
            @Value("${ticket.dependencies.ca:}") String ca) throws Exception {
        for (String value : new String[] {access, certificate, privateKey, ca}) {
            if (value == null || value.isBlank()) return MessagePermissions.unavailable();
        }
        return new AccessMessagePermissions(access, certificate, privateKey, ca);
    }
}
