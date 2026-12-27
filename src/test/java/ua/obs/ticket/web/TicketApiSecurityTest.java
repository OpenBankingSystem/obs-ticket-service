package ua.obs.ticket.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import ua.obs.ticket.application.AttachmentDownload;
import ua.obs.ticket.application.AttachmentService;
import ua.obs.ticket.application.TicketAdministration;
import ua.obs.ticket.application.TicketService;
import ua.obs.ticket.security.TicketSecurityConfiguration;

@WebMvcTest(controllers = {ClientTicketController.class, ManagerTicketController.class,
        ClientAttachmentController.class, ManagerAttachmentController.class,
        TicketAdminController.class, TicketDictionaryController.class})
@Import(TicketSecurityConfiguration.class)
class TicketApiSecurityTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean ua.obs.ticket.audit.AuditTrail centralAudit;
    private static final UUID CALLER = UUID.fromString("b590d9b0-03e5-42e4-92b0-b3dc94dd77ea");
    private static final UUID OTHER = UUID.fromString("3f8b0e0a-e971-4ff5-88f9-861617931558");
    private static final UUID TICKET = UUID.fromString("b7dcaf65-05a3-4cd9-b53a-db388d406cee");
    @Autowired private MockMvc mvc;
    @MockitoBean private TicketService tickets;
    @MockitoBean private AttachmentService attachments;
    @MockitoBean private TicketAdministration administration;
    @MockitoBean(name = "ticketJwtDecoder") private JwtDecoder decoder;
    @MockitoBean private ua.obs.ticket.application.MessagePermissions permissions;
    private static final ua.obs.ticket.application.ClientCaller CLIENT =
            new ua.obs.ticket.application.ClientCaller(CALLER, UUID.fromString("0f3c3a9e-5d55-4b1f-9a0e-2f7c1d2b3a4c"));

    @org.junit.jupiter.api.BeforeEach
    void permitMessages() {
        // Like the real adapter, the token subject is validated before Access is asked.
        org.mockito.stubbing.Answer<Object> granted = call -> {
            ua.obs.ticket.security.JwtIdentity.subject(call.getArgument(0));
            return CLIENT;
        };
        when(permissions.reader(any())).thenAnswer(granted);
        when(permissions.sender(any())).thenAnswer(granted);
    }

    @Test
    void requiresBearerAuthenticationAndRejectsBasicAuthentication() throws Exception {
        mvc.perform(get("/api/client/v1/tickets")).andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, org.hamcrest.Matchers.containsString("no-store")));
        mvc.perform(get("/api/client/v1/tickets").header(HttpHeaders.AUTHORIZATION, "Basic dXNlcjpwYXNz"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(tickets);
    }

    @Test
    void authenticatedJsonResponsesAreNotCachedAndStatelessRequestsCreateNoSession() throws Exception {
        when(tickets.listClient(CLIENT, null, null, 0, 20)).thenReturn(Page.empty());
        when(decoder.decode("client-token")).thenReturn(token("scope", "ticket.client"));
        var result = mvc.perform(get("/api/client/v1/tickets").header(HttpHeaders.AUTHORIZATION, "Bearer client-token"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, org.hamcrest.Matchers.containsString("no-store")))
                .andReturn();
        assertThat(result.getRequest().getSession(false)).isNull();
    }

    @Test
    void clientManagerAndAdminScopesCannotActAsEachOther() throws Exception {
        mvc.perform(get("/api/bank/v1/tickets/queue").with(caller("ticket.client"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/bank/v1/ticket-admin/groups").with(caller("ticket.client"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/client/v1/tickets").with(caller("ticket.manager"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/bank/v1/ticket-admin/groups").with(caller("ticket.manager"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/client/v1/tickets").with(caller("ticket.admin"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/bank/v1/tickets/queue").with(caller("ticket.admin"))).andExpect(status().isForbidden());
        verifyNoInteractions(tickets, administration);
    }

    @Test
    void managerClaimUsesTokenSubjectDespiteIdentityHeaders() throws Exception {
        mvc.perform(post("/api/bank/v1/tickets/" + TICKET + "/claim")
                        .with(caller("ticket.manager")).header("X-Manager-Id", OTHER))
                .andExpect(status().isOk());
        verify(tickets).claim(TICKET, CALLER);
    }

    @Test
    void clientCreationUsesTokenSubjectDespiteHeaderAndBodyIdentity() throws Exception {
        mvc.perform(post("/api/client/v1/tickets").with(caller("ticket.client"))
                        .header("X-User-Id", OTHER).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"type":"CREDIT","topic":"CREDITS","title":"Кредит","content":"Потрібна консультація","userId":"%s"}
                                """.formatted(OTHER)))
                .andExpect(status().isCreated());
        verify(tickets).create(eq(CLIENT), any());
    }

    @Test
    void validatesBodiesEnumsIdentifiersAndPaginationBeforeInvokingServices() throws Exception {
        mvc.perform(post("/api/client/v1/tickets").with(caller("ticket.client"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"CREDIT\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/client/v1/tickets").with(caller("ticket.client")).param("status", "UNKNOWN"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/client/v1/tickets/not-a-uuid").with(caller("ticket.client")))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/client/v1/tickets").with(caller("ticket.client")).param("size", "101"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/client/v1/tickets").with(caller("ticket.client")).param("page", "-1"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(tickets);
    }

    @Test
    void tokenSubjectMustBeCanonicalUuidEvenWhenAuthenticationIsInjected() throws Exception {
        mvc.perform(get("/api/client/v1/tickets").with(jwt().jwt(token -> token.subject("not-a-uuid"))
                        .authorities(new SimpleGrantedAuthority("SCOPE_ticket.client"))))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(tickets);
    }

    @Test
    void bearerScopeAndScpClaimsUseSpringAuthorityConversion() throws Exception {
        when(tickets.listClient(CLIENT, null, null, 0, 20)).thenReturn(Page.empty());
        when(tickets.queue(CALLER, 0, 20)).thenReturn(Page.empty());
        when(decoder.decode("client-token")).thenReturn(token("scope", "ticket.client"));
        when(decoder.decode("manager-token")).thenReturn(token("scp", List.of("ticket.manager")));
        when(decoder.decode("no-scopes")).thenReturn(token("scope", "unrelated"));
        mvc.perform(get("/api/client/v1/tickets").header(HttpHeaders.AUTHORIZATION, "Bearer client-token"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/bank/v1/tickets/queue").header(HttpHeaders.AUTHORIZATION, "Bearer manager-token"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/client/v1/tickets").header(HttpHeaders.AUTHORIZATION, "Bearer no-scopes"))
                .andExpect(status().isForbidden());
    }

    @Test
    void invalidTokensAreUnauthorizedAndAuthenticationOutagesAreUnavailable() throws Exception {
        when(decoder.decode("invalid-token")).thenThrow(new BadJwtException("private token diagnostic"));
        when(decoder.decode("unavailable-token")).thenThrow(new JwtException("private service diagnostic"));
        mvc.perform(get("/api/client/v1/tickets").header(HttpHeaders.AUTHORIZATION, "Bearer invalid-token"))
                .andExpect(status().isUnauthorized());
        String body = mvc.perform(get("/api/client/v1/tickets").header(HttpHeaders.AUTHORIZATION, "Bearer unavailable-token"))
                .andExpect(status().isServiceUnavailable()).andReturn().getResponse().getContentAsString();
        assertThat(body).contains("AUTHENTICATION_UNAVAILABLE").doesNotContain("private service diagnostic");
        verifyNoInteractions(tickets);
    }

    @Test
    void attachmentsAreDownloadedAsSafeNonCacheableFiles() throws Exception {
        when(attachments.downloadClient(TICKET, OTHER, CLIENT))
                .thenReturn(new AttachmentDownload("<test>.html", "text/html", "<script/>".getBytes()));
        mvc.perform(get("/api/client/v1/tickets/" + TICKET + "/attachments/" + OTHER).with(caller("ticket.client")))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_OCTET_STREAM_VALUE))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, org.hamcrest.Matchers.startsWith("attachment;")));
    }

    @Test
    void unexpectedFailuresDoNotExposeInternalMessages() throws Exception {
        when(tickets.getClient(TICKET, CLIENT)).thenThrow(new IllegalStateException("internal-database-secret"));
        String body = mvc.perform(get("/api/client/v1/tickets/" + TICKET).with(caller("ticket.client")))
                .andExpect(status().isInternalServerError()).andReturn().getResponse().getContentAsString();
        assertThat(body).contains("INTERNAL_ERROR").doesNotContain("internal-database-secret");
    }

    private static RequestPostProcessor caller(String scope) {
        return jwt().jwt(token -> token.subject(CALLER.toString()))
                .authorities(new SimpleGrantedAuthority("SCOPE_" + scope));
    }

    private static Jwt token(String claim, Object scopes) {
        return Jwt.withTokenValue("test").header("alg", "RS256").subject(CALLER.toString())
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).claim(claim, scopes).build();
    }
}
