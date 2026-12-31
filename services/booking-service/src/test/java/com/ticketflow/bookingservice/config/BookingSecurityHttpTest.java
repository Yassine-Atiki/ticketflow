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
    private static final String PAYMENT_TOKEN = "token-payment-service";
    private static final String PAYMENT_NO_SCOPE_TOKEN = "token-payment-no-scope";
    private static final String PAYMENT_WRONG_SCOPE_TOKEN = "token-payment-wrong-scope";
    private static final String PAYMENT_SCP_CLAIM_TOKEN = "token-payment-scp-claim";
    private static final String NOTIFICATION_TOKEN = "token-notification-m2m";
    private static final String WRONG_AUDIENCE_TOKEN = "token-payment-wrong-audience";
    private static final String WRONG_CLIENT_TOKEN = "token-payment-wrong-client";
    private static final String CLIENT_ID_ONLY_TOKEN = "token-payment-client-id-only";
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
        when(jwtDecoder.decode(PAYMENT_TOKEN)).thenReturn(paymentJwt(
                "payment-service", "payment-service-m2m", "booking-service", "openid booking-api"));
        when(jwtDecoder.decode(WRONG_AUDIENCE_TOKEN)).thenReturn(paymentJwt(
                "payment-service", "payment-service-m2m", "payment-service", "booking-api"));
        when(jwtDecoder.decode(WRONG_CLIENT_TOKEN)).thenReturn(paymentJwt(
                "payment-service", "another-service-m2m", "booking-service", "booking-api"));
        when(jwtDecoder.decode(CLIENT_ID_ONLY_TOKEN)).thenReturn(paymentJwtWithClientIdOnly(
                "payment-service", "payment-service-m2m", "booking-service"));
        when(jwtDecoder.decode(PAYMENT_NO_SCOPE_TOKEN)).thenReturn(paymentJwt(
                "payment-service", "payment-service-m2m", "booking-service", null));
        when(jwtDecoder.decode(PAYMENT_WRONG_SCOPE_TOKEN)).thenReturn(paymentJwt(
                "payment-service", "payment-service-m2m", "booking-service", "event-api"));
        when(jwtDecoder.decode(PAYMENT_SCP_CLAIM_TOKEN)).thenReturn(Jwt.withTokenValue("test-payment-scp-token")
                .header("alg", "none")
                .subject("payment-service")
                .claim("azp", "payment-service-m2m")
                .claim("scp", List.of("booking-api"))
                .audience(List.of("booking-service"))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build());
        when(jwtDecoder.decode(NOTIFICATION_TOKEN)).thenReturn(notificationJwt());
        when(jwtDecoder.decode(CLIENT_ID_ONLY_TOKEN)).thenReturn(paymentJwtWithClientIdOnly(
                "payment-service", "payment-service-m2m", "booking-service"));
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

    private static Jwt paymentJwt(String subject, String clientId, String audience, String scopes) {
        var builder = Jwt.withTokenValue("test-payment-token")
                .header("alg", "none")
                .subject(subject)
                .claim("azp", clientId)
                .audience(List.of(audience))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60));
        if (scopes != null) {
            // Keycloak emet le claim scope comme une chaine separee par des espaces.
            builder.claim("scope", scopes);
        }
        return builder.build();
    }

    private static Jwt notificationJwt() {
        return Jwt.withTokenValue("test-notification-token")
                .header("alg", "none")
                .subject("service-account-notification-service-m2m")
                .claim("azp", "notification-service-m2m")
                .claim("scope", "openid booking-api")
                .audience(List.of("booking-service"))
                .claim("realm_access", Map.of("roles", List.of("booking:notification:read")))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
    }

    private static Jwt paymentJwtWithClientIdOnly(
            String subject,
            String clientId,
            String audience
    ) {
        return Jwt.withTokenValue("test-payment-client-id-only-token")
                .header("alg", "none")
                .subject(subject)
                .claim("client_id", clientId)
                .claim("scope", "booking-api")
                .audience(List.of(audience))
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

    @Test
    void lectureInterneExigeClientPaymentAudienceEtScopeBooking() throws Exception {
        mvc.perform(get("/api/v1/internal/bookings/{id}", ownedBookingId)
                        .header("Authorization", "Bearer " + CUSTOMER_TOKEN))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/v1/internal/bookings/{id}", ownedBookingId)
                        .header("Authorization", "Bearer " + WRONG_CLIENT_TOKEN))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/v1/internal/bookings/{id}", ownedBookingId)
                        .header("Authorization", "Bearer " + CLIENT_ID_ONLY_TOKEN))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/v1/internal/bookings/{id}", ownedBookingId)
                        .header("Authorization", "Bearer " + WRONG_AUDIENCE_TOKEN))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/v1/internal/bookings/{id}", ownedBookingId)
                        .header("Authorization", "Bearer " + PAYMENT_NO_SCOPE_TOKEN))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/v1/internal/bookings/{id}", ownedBookingId)
                        .header("Authorization", "Bearer " + PAYMENT_WRONG_SCOPE_TOKEN))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/v1/internal/bookings/{id}", ownedBookingId)
                        .header("Authorization", "Bearer " + INVALID_TOKEN))
                .andExpect(status().isUnauthorized());

        mvc.perform(get("/api/v1/internal/bookings/{id}", ownedBookingId)
                        .header("Authorization", "Bearer " + NOTIFICATION_TOKEN))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/v1/internal/bookings/{id}", ownedBookingId)
                        .header("Authorization", "Bearer " + PAYMENT_SCP_CLAIM_TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ownedBookingId.toString()));

        mvc.perform(get("/api/v1/internal/bookings/{id}", ownedBookingId)
                        .header("Authorization", "Bearer " + PAYMENT_TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ownedBookingId.toString()))
                .andExpect(jsonPath("$.customerId").value(CUSTOMER.toString()))
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.totalAmount").value(150.00))
                .andExpect(jsonPath("$.currency").value("MAD"))
                .andExpect(jsonPath("$.expiresAt").exists())
                .andExpect(jsonPath("$.lines").doesNotExist());
    }

    @Test
    void leClientPaymentNePeutPasAppelerLesEndpointsInternesDeNotification() throws Exception {
        mvc.perform(get("/api/v1/internal/bookings/{bookingId}/notification-snapshot", ownedBookingId)
                        .header("Authorization", "Bearer " + PAYMENT_TOKEN))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/v1/internal/events/{eventId}/bookings", UUID.randomUUID())
                        .header("Authorization", "Bearer " + PAYMENT_TOKEN))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/v1/internal/events/{eventId}/cancellations/{cancellationId}/recipients",
                        UUID.randomUUID(), UUID.randomUUID())
                        .header("Authorization", "Bearer " + PAYMENT_TOKEN))
                .andExpect(status().isForbidden());
    }

    @Test
    void leClientNotificationConserveSesEndpointsEtNeLitPasLaRoutePayment() throws Exception {
        mvc.perform(get("/api/v1/internal/bookings/{bookingId}/notification-snapshot", ownedBookingId)
                        .header("Authorization", "Bearer " + NOTIFICATION_TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bookingId").value(ownedBookingId.toString()))
                .andExpect(jsonPath("$.totalAmount").doesNotExist());

        mvc.perform(get("/api/v1/internal/events/{eventId}/bookings", UUID.randomUUID())
                        .param("status", "CONFIRMED")
                        .param("page", "0")
                        .param("size", "1")
                        .header("Authorization", "Bearer " + NOTIFICATION_TOKEN))
                .andExpect(status().isOk());

        mvc.perform(get("/api/v1/internal/bookings/{id}", ownedBookingId)
                        .header("Authorization", "Bearer " + NOTIFICATION_TOKEN))
                .andExpect(status().isForbidden());
    }

    @Test
    void lectureInterneRetourne404PourUneReservationAbsente() throws Exception {
        mvc.perform(get("/api/v1/internal/bookings/{id}", UUID.randomUUID())
                        .header("Authorization", "Bearer " + PAYMENT_TOKEN))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BOOKING_NOT_FOUND"));
    }
}
