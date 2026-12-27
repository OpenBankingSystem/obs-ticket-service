package ua.obs.ticket.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import ua.obs.ticket.security.TicketSecurityConfiguration;

class TicketJwtDecoderTest {
    private static final String ISSUER = "https://issuer.example/realms/bank";
    private static final String AUDIENCE = "obs-ticket-api";
    private static final String SUBJECT = UUID.randomUUID().toString();
    private static HttpServer server;
    private static RSAKey signingKey;
    private static ECKey nextKey;
    private static JwtDecoder decoder;
    private static String jwkSetUri;

    @BeforeAll
    static void startJwkServer() throws Exception {
        signingKey = new RSAKeyGenerator(3072).keyID("bank-key").algorithm(JWSAlgorithm.RS256).generate();
        nextKey = new ECKeyGenerator(Curve.P_384).keyID("bank-next").algorithm(JWSAlgorithm.ES384).generate();
        byte[] jwks = new JWKSet(List.of(signingKey.toPublicJWK(), nextKey.toPublicJWK()))
                .toString().getBytes(StandardCharsets.UTF_8);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/jwks", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, jwks.length);
            try (var response = exchange.getResponseBody()) {
                response.write(jwks);
            }
        });
        server.start();
        jwkSetUri = "http://127.0.0.1:" + server.getAddress().getPort() + "/jwks";
        decoder = new TicketSecurityConfiguration().ticketJwtDecoder(ISSUER, jwkSetUri, AUDIENCE, "RS256");
    }

    @AfterAll
    static void stopJwkServer() {
        if (server != null) server.stop(0);
    }

    @Test
    void acceptsOnlySignedTokensForConfiguredIssuerAudienceAndUuidSubject() throws Exception {
        String token = signed(claims().build(), signingKey, JWSAlgorithm.RS256);
        assertThat(decoder.decode(token).getSubject()).isEqualTo(SUBJECT);
    }

    @Test
    void acceptsBothKeysOnlyDuringConfiguredRotationAndStillRequiresAudienceAndKid() throws Exception {
        var configuration = new TicketSecurityConfiguration();
        JwtDecoder rotating = configuration.ticketJwtDecoder(ISSUER, jwkSetUri, AUDIENCE, "RS256, ES384");
        JwtDecoder migrated = configuration.ticketJwtDecoder(ISSUER, jwkSetUri, AUDIENCE, "ES384");
        String legacy = signed(claims().build(), signingKey, JWSAlgorithm.RS256);
        String next = signedEc(claims().build(), nextKey.getKeyID());
        assertThat(rotating.decode(legacy).getSubject()).isEqualTo(SUBJECT);
        assertThat(rotating.decode(next).getSubject()).isEqualTo(SUBJECT);
        assertThat(migrated.decode(next).getSubject()).isEqualTo(SUBJECT);
        assertThatThrownBy(() -> decoder.decode(next)).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> migrated.decode(legacy)).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> rotating.decode(signedEc(claims().build(), null))).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> rotating.decode(signedEc(claims().build(), signingKey.getKeyID())))
                .isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> rotating.decode(signedEc(claims().audience("obs-corporate-api").build(), nextKey.getKeyID())))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void discoversNewKidAndKeepsOldKeyWithoutRestartingDecoder() throws Exception {
        var published = new AtomicReference<>(new JWKSet(signingKey.toPublicJWK()));
        var requests = new AtomicInteger();
        var route = server.createContext("/rolling-jwks", exchange -> {
            requests.incrementAndGet();
            byte[] body = published.get().toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var response = exchange.getResponseBody()) {
                response.write(body);
            }
        });
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + route.getPath();
            var rotating = new TicketSecurityConfiguration().ticketJwtDecoder(ISSUER, url, AUDIENCE, "RS256,ES384");
            String oldToken = signed(claims().build(), signingKey, JWSAlgorithm.RS256);
            assertThat(rotating.decode(oldToken).getSubject()).isEqualTo(SUBJECT);
            int initialRequests = requests.get();
            assertThat(initialRequests).isPositive();

            published.set(new JWKSet(List.of(signingKey.toPublicJWK(), nextKey.toPublicJWK())));
            String newToken = signedEc(claims().build(), nextKey.getKeyID());
            assertThat(rotating.decode(newToken).getSubject()).isEqualTo(SUBJECT);
            assertThat(requests.get()).isGreaterThan(initialRequests);
            assertThat(rotating.decode(oldToken).getSubject()).isEqualTo(SUBJECT);
        } finally {
            server.removeContext(route);
        }
    }

    @Test
    void doesNotFollowJwksRedirects() throws Exception {
        var route = server.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().set("Location", jwkSetUri);
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + route.getPath();
            var redirecting = new TicketSecurityConfiguration().ticketJwtDecoder(ISSUER, url, AUDIENCE, "RS256");
            String token = signed(claims().build(), signingKey, JWSAlgorithm.RS256);
            assertThatThrownBy(() -> redirecting.decode(token)).isInstanceOf(JwtException.class);
        } finally {
            server.removeContext(route);
        }
    }

    @Test
    void acceptsHttpsOrExplicitLoopbackJwksAndRejectsUserInfoAndFragments() {
        var configuration = new TicketSecurityConfiguration();
        for (String endpoint : List.of("https://issuer.example/jwks", "http://localhost:8080/jwks",
                "http://127.0.0.1/jwks", "http://[::1]/jwks")) {
            assertThat(configuration.ticketJwtDecoder(ISSUER, endpoint, AUDIENCE, "RS256")).isNotNull();
        }
        for (String endpoint : List.of("http://issuer.example/jwks", "http://localhost.example/jwks",
                "http://user@127.0.0.1/jwks", "https://user@issuer.example/jwks", "https://issuer.example/jwks#keys",
                "http://[::1]/jwks#keys", "file:///jwks")) {
            assertThatThrownBy(() -> configuration.ticketJwtDecoder(ISSUER, endpoint, AUDIENCE, "RS256"))
                    .as(endpoint).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void invalidOverlapConfigurationFailsAtStartup() {
        var configuration = new TicketSecurityConfiguration();
        for (String algorithms : List.of("", "RS256,", "HS256,ES384", "none,RS256", "ES384,ES384", "RS256,RS512")) {
            assertThatThrownBy(() -> configuration.ticketJwtDecoder(ISSUER, jwkSetUri, AUDIENCE, algorithms))
                    .as(algorithms).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void acceptsConfiguredUrnIssuerAndStillRequiresHttpJwkEndpoint() throws Exception {
        String urnIssuer = "urn:obs:client-auth";
        var configuration = new TicketSecurityConfiguration();
        JwtDecoder urnDecoder = configuration.ticketJwtDecoder(urnIssuer, jwkSetUri, AUDIENCE, "RS256");
        String token = signed(claims().issuer(urnIssuer).build(), signingKey, JWSAlgorithm.RS256);
        assertThat(urnDecoder.decode(token).getSubject()).isEqualTo(SUBJECT);
        assertThatThrownBy(() -> configuration.ticketJwtDecoder(urnIssuer, "urn:obs:jwks", AUDIENCE, "RS256"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsWrongIssuerAudienceInvalidSubjectAndMissingExpiration() throws Exception {
        reject(claims().issuer("https://foreign.example").build());
        reject(claims().audience("other-api").build());
        reject(claims().subject("not-a-uuid").build());
        reject(claims().subject("1-1-1-1-1").build());
        reject(claims().expirationTime(null).build());
    }

    @Test
    void rejectsExpiredAndNotYetValidTokens() throws Exception {
        reject(claims().expirationTime(Date.from(Instant.now().minusSeconds(180))).build());
        reject(claims().notBeforeTime(Date.from(Instant.now().plusSeconds(180))).build());
    }

    @Test
    void rejectsWrongSignatureAndUnconfiguredAlgorithm() throws Exception {
        RSAKey attacker = new RSAKeyGenerator(2048).keyID("bank-key").generate();
        String forged = signed(claims().build(), attacker, JWSAlgorithm.RS256);
        assertThatThrownBy(() -> decoder.decode(forged)).isInstanceOf(JwtException.class);
        String wrongAlgorithm = signed(claims().build(), signingKey, JWSAlgorithm.RS512);
        assertThatThrownBy(() -> decoder.decode(wrongAlgorithm)).isInstanceOf(JwtException.class);
    }

    @Test
    void missingSettingsAndSymmetricAlgorithmsFailClosed() {
        var configuration = new TicketSecurityConfiguration();
        assertThatThrownBy(() -> configuration.ticketJwtDecoder("", "https://issuer.example/jwks", AUDIENCE, "RS256"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> configuration.ticketJwtDecoder(ISSUER, "", AUDIENCE, "RS256"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> configuration.ticketJwtDecoder(ISSUER, "https://issuer.example/jwks", "", "RS256"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> configuration.ticketJwtDecoder(ISSUER, "https://issuer.example/jwks", AUDIENCE, "HS256"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static JWTClaimsSet.Builder claims() {
        return new JWTClaimsSet.Builder().issuer(ISSUER).audience(AUDIENCE).subject(SUBJECT)
                .issueTime(Date.from(Instant.now())).expirationTime(Date.from(Instant.now().plusSeconds(300)))
                .claim("scope", "ticket.client");
    }

    private static void reject(JWTClaimsSet claims) throws Exception {
        String token = signed(claims, signingKey, JWSAlgorithm.RS256);
        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }

    private static String signedEc(JWTClaimsSet claims, String kid) throws JOSEException {
        SignedJWT token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES384).keyID(kid).build(), claims);
        token.sign(new ECDSASigner(nextKey));
        return token.serialize();
    }

    private static String signed(JWTClaimsSet claims, RSAKey key, JWSAlgorithm algorithm) throws JOSEException {
        SignedJWT token = new SignedJWT(new JWSHeader.Builder(algorithm).keyID(key.getKeyID()).build(), claims);
        token.sign(new RSASSASigner(key));
        return token.serialize();
    }
}
