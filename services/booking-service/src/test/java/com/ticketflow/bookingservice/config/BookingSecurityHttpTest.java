package com.ticketflow.bookingservice.config;

import com.ticketflow.bookingservice.persistence.Booking;
import com.ticketflow.bookingservice.persistence.BookingRepository;
import com.ticketflow.bookingservice.service.BookingPricing;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Securite HTTP des endpoints Booking : roles realm Keycloak, claim sub,
 * 401 sans jeton, 403 sans role CUSTOMER, controle de propriete conserve.
 */
@SpringBootTest
@AutoConfigureMockMvc
class BookingSecurityHttpTest {

    private static final String CUSTOMER_TOKEN = "token-customer";
    private static final String ADMIN_TOKEN = "token-admin";
    private static final String NO_ROLE_TOKEN = "token-no-role";
    private static final String SERVICE_TOKEN = "token-service";
    private static final String INVALID_TOKEN = "token-invalid";

    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID OTHER_CUSTOMER = UUID.randomUUID();

    @MockitoBean
    JwtDecoder jwtDecoder;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private BookingRepository repository;

    private UUID ownedBookingId;

    @BeforeEach
    void stubDecoderAndSeedBooking() {
        when(jwtDecoder.decode(CUSTOMER_TOKEN)).thenReturn(
                jwt(CUSTOMER.toString(), List.of("CUSTOMER")));
        when(jwtDecoder.decode(ADMIN_TOKEN)).thenReturn(jwt(UUID.randomUUID().toString(), List.of("ADMIN")));
        when(jwtDecoder.decode(NO_ROLE_TOKEN)).thenReturn(jwt(CUSTOMER.toString(), List.of()));
        when(jwtDecoder.decode(SERVICE_TOKEN)).thenReturn(jwt("booking-service-m2m", List.of()));
        when(jwtDecoder.decode(INVALID_TOKEN)).thenThrow(new JwtValidationException(
                "Jeton invalide", List.of(new org.springframework.security.oauth2.core.OAuth2Error("invalid_token"))));

        ownedBookingId = UUID.randomUUID();
        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(UUID.randomUUID(), 1, new BigDecimal("150.00"))),
                new BigDecimal("150.00"), "MAD"
        );
        repository.saveAndFlush(new Booking(
                ownedBookingId, CUSTOMER, UUID.randomUUID(),
                "security-" + ownedBookingId, quote,
                Instant.now().minusSeconds(60), Instant.now().plusSeconds(600)
        ));
    }

    private static Jwt jwt(String subject, List<String> roles) {
        return Jwt.withTokenValue("test-token")
                .header("alg", "none")
                .subject(subject)
                .claim("realm_access", Map.of("roles", roles))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
    }

    @Test
    void sansJetonToutesLesRoutesClientRenvoient401() throws Exception {
        mvc.perform(post("/api/v1/bookings"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        mvc.perform(get("/api/v1/me/bookings"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        mvc.perform(post("/api/v1/bookings/{id}/cancel", UUID.randomUUID()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        mvc.perform(get("/api/v1/bookings/{id}", UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unJetonInvalideRenvoie401() throws Exception {
        mvc.perform(get("/api/v1/me/bookings").header("Authorization", "Bearer " + INVALID_TOKEN))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unJetonSansRoleRealmRenvoie403() throws Exception {
        mvc.perform(get("/api/v1/me/bookings").header("Authorization", "Bearer " + NO_ROLE_TOKEN))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mvc.perform(get("/api/v1/bookings/{id}", ownedBookingId)
                        .header("Authorization", "Bearer " + NO_ROLE_TOKEN))
                .andExpect(status().isForbidden());
    }

    @Test
    void unCompteDeServiceSansRoleCustomerRenvoie403() throws Exception {
        mvc.perform(get("/api/v1/me/bookings").header("Authorization", "Bearer " + SERVICE_TOKEN))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/bookings/{id}/cancel", ownedBookingId)
                        .header("Authorization", "Bearer " + SERVICE_TOKEN))
                .andExpect(status().isForbidden());
    }

    @Test
    void unAutreRoleQueCustomerRenvoie403() throws Exception {
        mvc.perform(get("/api/v1/me/bookings").header("Authorization", "Bearer " + ADMIN_TOKEN))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/bookings").header("Authorization", "Bearer " + ADMIN_TOKEN))
                .andExpect(status().isForbidden());
    }

    @Test
    void leRoleCustomerEtLeClaimSubAutorisentLeProprietaire() throws Exception {
        mvc.perform(get("/api/v1/bookings/{id}", ownedBookingId)
                        .header("Authorization", "Bearer " + CUSTOMER_TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ownedBookingId.toString()))
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"));

        var response = mvc.perform(get("/api/v1/me/bookings")
                        .header("Authorization", "Bearer " + CUSTOMER_TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").exists())
                .andReturn().getResponse().getContentAsString();

        assertTrue(response.contains(ownedBookingId.toString()),
                "La liste du propriétaire doit contenir sa réservation.");
    }

    @Test
    void unAutreClientNeVoitPasLeDetailDeLaReservation() throws Exception {
        when(jwtDecoder.decode("token-other-customer")).thenReturn(
                jwt(OTHER_CUSTOMER.toString(), List.of("CUSTOMER")));

        mvc.perform(get("/api/v1/bookings/{id}", ownedBookingId)
                        .header("Authorization", "Bearer token-other-customer"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BOOKING_NOT_FOUND"));
    }

    @Test
    void unAutreClientNePeutPasAnnulerLaReservation() throws Exception {
        when(jwtDecoder.decode("token-other-customer")).thenReturn(
                jwt(OTHER_CUSTOMER.toString(), List.of("CUSTOMER")));

        mvc.perform(post("/api/v1/bookings/{id}/cancel", ownedBookingId)
                        .header("Authorization", "Bearer token-other-customer")
                        .contentType("application/json")
                        .content("{\"reason\":\"Tentative d'un autre client\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertEquals("PENDING_PAYMENT",
                repository.findById(ownedBookingId).orElseThrow().getStatus());
    }

    @Test
    void lesEndpointsTechniquesRestentAccessiblesSansJeton() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/openapi.yml")).andExpect(status().isOk());
    }

    @Test
    void uneRouteInconnueResteRefusee() throws Exception {
        mvc.perform(get("/api/v1/internal/bookings/" + UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
    }
}
