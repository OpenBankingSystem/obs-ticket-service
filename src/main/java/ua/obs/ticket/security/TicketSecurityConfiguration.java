package ua.obs.ticket.security;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.client.RestTemplate;

@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
public class TicketSecurityConfiguration {
    @Bean
    @ConditionalOnProperty(name = "ticket.authentication.mode", havingValue = "jwt", matchIfMissing = true)
    public JwtDecoder ticketJwtDecoder(
            @Value("${ticket.jwt.issuer:${TICKET_JWT_ISSUER:}}") String issuer,
            @Value("${ticket.jwt.jwk-set-uri:${TICKET_JWT_JWK_SET_URI:}}") String jwkSetUri,
            @Value("${ticket.jwt.audience:${TICKET_JWT_AUDIENCE:obs-ticket-api}}") String audience,
            @Value("${ticket.jwt.algorithm:${TICKET_JWT_ALGORITHM:RS256}}") String algorithm) {
        requireAbsoluteUri(issuer, "JWT issuer");
        requireJwksUri(jwkSetUri);
        Set<SignatureAlgorithm> allowed = signatureAlgorithms(algorithm);
        var builder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri)
                .restOperations(jwksClient())
                .jwsAlgorithms(algorithms -> algorithms.addAll(allowed));
        if (allowed.size() > 1) {
            // During rotation require a unique key selected by kid and the configured algorithm.
            builder.jwtProcessorCustomizer(processor -> {
                var selector = processor.getJWSKeySelector();
                processor.setJWSKeySelector((header, context) -> {
                    if (header.getKeyID() == null || header.getKeyID().isBlank()) return List.of();
                    var matches = selector.selectJWSKeys(header, context);
                    return matches.size() == 1 ? matches : List.of();
                });
            });
        }
        NimbusJwtDecoder decoder = builder.build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer), new TicketJwtValidator(audience)));
        return decoder;
    }

    @Bean
    public SecurityFilterChain ticketSecurityFilterChain(HttpSecurity http, JwtDecoder decoder) throws Exception {
        AuthenticationEntryPoint entryPoint = (request, response, exception) -> {
            boolean membershipDenied = exception.getCause() instanceof AuthContextJwtDecoder.MembershipDeniedException;
            if (exception instanceof AuthenticationServiceException || membershipDenied) {
                response.setStatus(membershipDenied ? 403 : 503);
                response.setContentType("application/json");
                response.setHeader("Cache-Control", "no-store");
                response.getWriter().write(membershipDenied ? "{\"code\":\"ACCESS_DENIED\"}" : "{\"code\":\"AUTHENTICATION_UNAVAILABLE\"}");
            } else {
                new BearerTokenAuthenticationEntryPoint().commence(request, response, exception);
            }
        };
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/liveness",
                                "/actuator/health/readiness").permitAll()
                        .requestMatchers("/api/bank/v1/ticket-admin/**").hasAuthority("SCOPE_ticket.admin")
                        .requestMatchers("/api/bank/v1/tickets", "/api/bank/v1/tickets/**")
                                .hasAuthority("SCOPE_ticket.manager")
                        .requestMatchers("/api/client/v1/tickets", "/api/client/v1/tickets/**")
                                .hasAuthority("SCOPE_ticket.client")
                        .requestMatchers(HttpMethod.GET, "/api/v1/ticket-topics", "/api/v1/ticket-types")
                                .hasAnyAuthority("SCOPE_ticket.client", "SCOPE_ticket.manager", "SCOPE_ticket.admin")
                        .anyRequest().denyAll())
                .addFilterAfter(new ua.obs.ticket.audit.TicketRequestAuditFilter(), BearerTokenAuthenticationFilter.class)
                .oauth2ResourceServer(oauth -> oauth.jwt(jwt -> jwt.decoder(decoder))
                        .authenticationEntryPoint(entryPoint)
                        .withObjectPostProcessor(new ObjectPostProcessor<BearerTokenAuthenticationFilter>() {
                            @Override public <O extends BearerTokenAuthenticationFilter> O postProcess(O filter) {
                                filter.setAuthenticationFailureHandler((request, response, exception) -> entryPoint.commence(request, response, exception));
                                return filter;
                            }
                        }))
                .build();
    }

    private static Set<SignatureAlgorithm> signatureAlgorithms(String value) {
        Set<SignatureAlgorithm> allowed = EnumSet.noneOf(SignatureAlgorithm.class);
        for (String entry : value.split(",", -1)) {
            SignatureAlgorithm algorithm = SignatureAlgorithm.from(entry.strip());
            if (algorithm == null || !allowed.add(algorithm)) {
                throw new IllegalArgumentException("JWT algorithms must be distinct asymmetric signature algorithms");
            }
        }
        // Existing IdPs may pin a single algorithm. Overlap is limited to separate RSA and EC keys.
        if (allowed.size() > 1 && !allowed.equals(Set.of(SignatureAlgorithm.RS256, SignatureAlgorithm.ES384))) {
            throw new IllegalArgumentException("JWT algorithm overlap requires RS256 and ES384");
        }
        return allowed;
    }

    private static RestTemplate jwksClient() {
        // A redirect target would not have passed requireJwksUri, including the loopback check.
        var requests = new SimpleClientHttpRequestFactory() {
            @Override
            protected void prepareConnection(HttpURLConnection connection, String method) throws IOException {
                super.prepareConnection(connection, method);
                connection.setInstanceFollowRedirects(false);
            }
        };
        requests.setConnectTimeout(Integer.getInteger("sun.net.client.defaultConnectTimeout", 30_000));
        requests.setReadTimeout(Integer.getInteger("sun.net.client.defaultReadTimeout", 30_000));
        return new RestTemplate(requests);
    }

    private static void requireJwksUri(String value) {
        URI uri = requireAbsoluteUri(value, "JWT JWK set URI");
        String host = uri.getHost();
        boolean localHttp = "http".equalsIgnoreCase(uri.getScheme())
                && ("localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host) || "[::1]".equals(host));
        if (host == null || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                || (!"https".equalsIgnoreCase(uri.getScheme()) && !localHttp)) {
            throw new IllegalArgumentException("JWKS requires HTTPS without user info or fragment. HTTP is for loopback only.");
        }
    }

    private static URI requireAbsoluteUri(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must be configured");
        }
        URI uri = URI.create(value);
        if (!uri.isAbsolute()) {
            throw new IllegalArgumentException(field + " must be an absolute URI");
        }
        return uri;
    }
}
