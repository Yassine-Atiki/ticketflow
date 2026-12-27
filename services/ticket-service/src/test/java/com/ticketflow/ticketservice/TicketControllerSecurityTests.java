package com.ticketflow.ticketservice;

import com.ticketflow.ticketservice.api.TicketPage;
import com.ticketflow.ticketservice.api.MyTicketDetail;
import com.ticketflow.ticketservice.entity.Ticket;
import com.ticketflow.ticketservice.entity.TicketStatus;
import com.ticketflow.ticketservice.repository.TicketRepository;
import com.ticketflow.ticketservice.security.ControlCodeCipher;
import com.ticketflow.ticketservice.security.ControlCodeFingerprint;
import com.ticketflow.ticketservice.security.TicketVerificationRateLimit;
import com.ticketflow.ticketservice.service.TicketQueryService;
import com.ticketflow.ticketservice.service.TicketCheckInAvailability;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.time.Instant;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.nullValue;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TicketControllerSecurityTests {
    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private TicketRepository repository;

    @MockitoBean
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private ControlCodeCipher controlCodeCipher;

    @MockitoBean
    private TicketQueryService queryService;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @MockitoBean
    private TicketVerificationRateLimit rateLimit;

    @MockitoBean
    private TicketCheckInAvailability checkInAvailability;

    private static final String VERIFY_PATH = "/api/v1/tickets/verify";
    private static final String CHECK_IN_PATH = "/api/v1/tickets/check-in";
    private static final String CODE = "tkt_test_code_123456789012345678901234567890";
    private static final String VERIFY_BODY = "{\"controlCode\":\"" + CODE + "\"}";

    @Test
    void checkInUnavailableDoesNotConsumeTicketOrCountAttempt() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE)).when(checkInAvailability).requireAvailable();

        mvc.perform(post(CHECK_IN_PATH).contentType(MediaType.APPLICATION_JSON).content(VERIFY_BODY)
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));

        verifyNoInteractions(repository, rateLimit, jdbcTemplate);
    }

    @Test
    void checkInConsumesOnceAndVerificationShowsUsed() throws Exception {
        var ticket = new Ticket(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                1, "customer-a", UUID.randomUUID(), TicketStatus.ISSUED, Instant.now());
        when(repository.findForCheckIn(ControlCodeFingerprint.of(CODE))).thenReturn(Optional.of(ticket));
        when(repository.findByControlCodeFingerprint(ControlCodeFingerprint.of(CODE))).thenReturn(Optional.of(ticket));
        var admin = jwt().jwt(t -> t.subject("check-in-admin")).authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
        var response = mvc.perform(post(CHECK_IN_PATH).contentType(MediaType.APPLICATION_JSON).content(VERIFY_BODY).with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticketId").value(ticket.getId().toString()))
                .andExpect(jsonPath("$.status").value("USED"))
                .andExpect(jsonPath("$.usedAt").isNotEmpty())
                .andExpect(jsonPath("$.controlCode").doesNotExist())
                .andExpect(header().exists("X-Correlation-Id"))
                .andReturn().getResponse();
        var firstUse = ticket.getUsedAt();
        mvc.perform(post(CHECK_IN_PATH).contentType(MediaType.APPLICATION_JSON).content(VERIFY_BODY).with(admin))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.status").value(409));
        org.junit.jupiter.api.Assertions.assertEquals(firstUse, ticket.getUsedAt());
        mvc.perform(post(VERIFY_PATH).contentType(MediaType.APPLICATION_JSON).content(VERIFY_BODY).with(admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("USED"));
        verify(jdbcTemplate).update(org.mockito.ArgumentMatchers.contains("INSERT INTO public.ticket_check_in_audit"),
                eq(ticket.getId()), eq("check-in-admin"),
                eq(firstUse.atOffset(java.time.ZoneOffset.UTC)),
                eq(UUID.fromString(response.getHeader("X-Correlation-Id"))));
    }

    @Test
    void checkInRejectsUnknownAndCancelledTickets() throws Exception {
        var admin = jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
        mvc.perform(post(CHECK_IN_PATH).contentType(MediaType.APPLICATION_JSON).content(VERIFY_BODY).with(admin))
                .andExpect(status().isNotFound());
        var cancelled = new Ticket(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                1, "customer-a", UUID.randomUUID(), TicketStatus.CANCELLED, Instant.now());
        when(repository.findForCheckIn(ControlCodeFingerprint.of(CODE))).thenReturn(Optional.of(cancelled));
        mvc.perform(post(CHECK_IN_PATH).contentType(MediaType.APPLICATION_JSON).content(VERIFY_BODY).with(admin))
                .andExpect(status().isConflict());
        org.junit.jupiter.api.Assertions.assertEquals(TicketStatus.CANCELLED, cancelled.getStatus());
        org.junit.jupiter.api.Assertions.assertNull(cancelled.getUsedAt());
    }

    @Test
    void checkInRejectsUnauthorizedInvalidAndRateLimitedAttempts() throws Exception {
        mvc.perform(post(CHECK_IN_PATH).contentType(MediaType.APPLICATION_JSON).content(VERIFY_BODY))
                .andExpect(status().isUnauthorized());
        when(jwtDecoder.decode("invalid")).thenThrow(new BadJwtException("invalid"));
        mvc.perform(post(CHECK_IN_PATH).header("Authorization", "Bearer invalid")
                        .contentType(MediaType.APPLICATION_JSON).content(VERIFY_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(CHECK_IN_PATH).contentType(MediaType.APPLICATION_JSON).content(VERIFY_BODY)
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"))))
                .andExpect(status().isForbidden());
        mvc.perform(post(CHECK_IN_PATH).contentType(MediaType.APPLICATION_JSON).content("{\"controlCode\":\"short\"}")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isBadRequest());
        when(rateLimit.retryAfterSeconds("admin-a")).thenReturn(12);
        mvc.perform(post(CHECK_IN_PATH).contentType(MediaType.APPLICATION_JSON).content(VERIFY_BODY)
                        .with(jwt().jwt(t -> t.subject("admin-a")).authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "12"));
        org.mockito.Mockito.verifyNoInteractions(repository);
    }

    @Test
    void internalErrorsDoNotExposeSensitiveValues() throws Exception {
        when(repository.findByControlCodeFingerprint(ControlCodeFingerprint.of(CODE)))
                .thenThrow(new IllegalStateException("sensitive-test-value"));
        mvc.perform(post(VERIFY_PATH).contentType(MediaType.APPLICATION_JSON).content(VERIFY_BODY)
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Erreur interne"))
                .andExpect(jsonPath("$.trace").doesNotExist());
    }

    @Test
    void adminGets429AndRetryAfterWhenLimitIsReached() throws Exception {
        when(rateLimit.retryAfterSeconds("admin-a")).thenReturn(12);
        mvc.perform(post(VERIFY_PATH).contentType(MediaType.APPLICATION_JSON).content(VERIFY_BODY)
                        .with(jwt().jwt(token -> token.subject("admin-a"))
                                .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "12"))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(429));
    }

    @Test
    void adminCanVerifyACancelledTicketWithoutGettingItsCode() throws Exception {
        var ticket = new Ticket(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                1, "customer-a", UUID.randomUUID(), TicketStatus.CANCELLED, Instant.now());
        when(repository.findByControlCodeFingerprint(ControlCodeFingerprint.of(CODE)))
                .thenReturn(Optional.of(ticket));

        mvc.perform(post(VERIFY_PATH).contentType(MediaType.APPLICATION_JSON).content(VERIFY_BODY)
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.recognized").value(true))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.ticketId").value(ticket.getId().toString()))
                .andExpect(jsonPath("$.controlCode").doesNotExist());
    }

    @Test
    void adminGetsUnknownWhenTheCodeDoesNotExist() throws Exception {
        mvc.perform(post(VERIFY_PATH).contentType(MediaType.APPLICATION_JSON).content(VERIFY_BODY)
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recognized").value(false))
                .andExpect(jsonPath("$.status").value("UNKNOWN"))
                .andExpect(jsonPath("$.ticketId").value(nullValue()));
    }

    @Test
    void verificationRejectsMissingTokenAndCustomerRole() throws Exception {
        mvc.perform(post(VERIFY_PATH).contentType(MediaType.APPLICATION_JSON).content(VERIFY_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(VERIFY_PATH).contentType(MediaType.APPLICATION_JSON).content(VERIFY_BODY)
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void verificationRejectsInvalidCodeLength() throws Exception {
        mvc.perform(post(VERIFY_PATH).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"controlCode\":\"short\"}")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void rejectsAnonymousCaller() throws Exception {
        mvc.perform(get("/api/v1/me/tickets"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void rejectsInvalidToken() throws Exception {
        when(jwtDecoder.decode("invalid")).thenThrow(new BadJwtException("invalid"));
        mvc.perform(get("/api/v1/me/tickets").header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void rejectsCallerWithoutCustomerRole() throws Exception {
        mvc.perform(get("/api/v1/me/tickets")
                        .with(jwt().jwt(token -> token.subject("organizer-a"))
                                .authorities(new SimpleGrantedAuthority("ROLE_ORGANIZER"))))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void usesJwtSubjectForTheCustomerQuery() throws Exception {
        when(queryService.listMine(eq("customer-a"), eq(0), eq(20), eq(null)))
                .thenReturn(new TicketPage(List.of(), 0, 20, 0, 0));
        mvc.perform(get("/api/v1/me/tickets")
                        .with(jwt().jwt(token -> token.subject("customer-a"))
                                .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER")))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        verify(queryService).listMine("customer-a", 0, 20, null);
    }

    @Test
    void convertsTheRealmCustomerRoleFromARealBearerHeader() throws Exception {
        Jwt token = Jwt.withTokenValue("valid")
                .header("alg", "RS256")
                .subject("customer-a")
                .claim("realm_access", Map.of("roles", List.of("CUSTOMER")))
                .build();
        when(jwtDecoder.decode("valid")).thenReturn(token);
        when(queryService.listMine("customer-a", 0, 20, null))
                .thenReturn(new TicketPage(List.of(), 0, 20, 0, 0));

        mvc.perform(get("/api/v1/me/tickets").header("Authorization", "Bearer valid"))
                .andExpect(status().isOk());
    }

    @Test
    void rejectsInvalidPagination() throws Exception {
        mvc.perform(get("/api/v1/me/tickets?page=-1&size=101")
                        .with(jwt().jwt(token -> token.subject("customer-a"))
                                .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"))))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void returns404WhenTicketIsNotMine() throws Exception {
        UUID ticketId = UUID.randomUUID();

        when(queryService.findMine(ticketId, "customer-a"))
                .thenReturn(Optional.empty());

        mvc.perform(get("/api/v1/me/tickets/{ticketId}", ticketId)
                        .with(jwt().jwt(token -> token.subject("customer-a"))
                                .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"))))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404));

        verify(queryService).findMine(ticketId, "customer-a");
    }

    @Test
    void returnsMyTicketDetails() throws Exception {
        UUID ticketId = UUID.randomUUID();
        var detail = new MyTicketDetail(ticketId, UUID.randomUUID(), UUID.randomUUID(),
                1, UUID.randomUUID(), TicketStatus.ISSUED, Instant.now(), "tkt_test_code");
        when(queryService.findMine(ticketId, "customer-a"))
                .thenReturn(Optional.of(detail));

        mvc.perform(get("/api/v1/me/tickets/{ticketId}", ticketId)
                        .with(jwt().jwt(token -> token.subject("customer-a"))
                                .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"))))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.ticketId").value(ticketId.toString()))
                .andExpect(jsonPath("$.unitIndex").value(1))
                .andExpect(jsonPath("$.controlCode").value(detail.controlCode()))
                .andExpect(jsonPath("$.status").value("ISSUED"));

        verify(queryService).findMine(ticketId, "customer-a");
    }
}
