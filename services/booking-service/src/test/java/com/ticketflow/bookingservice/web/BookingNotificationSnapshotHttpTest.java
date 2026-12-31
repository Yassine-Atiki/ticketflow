package com.ticketflow.bookingservice.web;

import com.ticketflow.bookingservice.persistence.Booking;
import com.ticketflow.bookingservice.persistence.BookingRepository;
import com.ticketflow.bookingservice.service.BookingPricing;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;

/**
 * HTTP contract of GET /api/v1/internal/bookings/{bookingId}/notification-snapshot,
 * including the security matrix of the validated Booking -> Notification contract:
 * client notification-service-m2m, realm role booking:notification:read,
 * audience booking-service, OAuth2 client credentials. The decoder is mocked, so the
 * signature/issuer/expiration checks are exercised in production by the resource server;
 * the audience is also verified by the authorities converter to fail closed here.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BookingNotificationSnapshotHttpTest {

    private static final UUID BOOKING_ID = UUID.randomUUID();
    private static final UUID CUSTOMER_ID = UUID.randomUUID();
    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final UUID TIER_ID = UUID.randomUUID();
    private static final String TOKEN = "notification-m2m-test-token";
    private static final String SNAPSHOT_PATH =
            "/api/v1/internal/bookings/" + BOOKING_ID + "/notification-snapshot";
    private static final String MISSING_PATH =
            "/api/v1/internal/bookings/" + UUID.randomUUID() + "/notification-snapshot";

    @LocalServerPort
    private int port;

    @Autowired
    private BookingRepository repository;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @BeforeEach
    void seedBooking() {
        // Lines are persisted by cascade without orphan removal: clear them first
        // so each test starts from a clean booking table.
        jdbc.update("DELETE FROM booking_line");
        repository.deleteAll();
        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(TIER_ID, 2, new BigDecimal("150.00"))),
                new BigDecimal("300.00"),
                "MAD"
        );
        var now = Instant.now();
        repository.saveAndFlush(new Booking(
                BOOKING_ID, CUSTOMER_ID, EVENT_ID,
                "notification-snapshot-" + UUID.randomUUID(),
                quote, now, now.plusSeconds(900)
        ));
    }

    @Test
    void returnsTheMinimalSnapshotForTheAuthorizedNotificationClient() {
        Mockito.when(jwtDecoder.decode(TOKEN)).thenReturn(jwt(
                "service-account-notification-service-m2m",
                "notification-service-m2m",
                List.of("booking-service"),
                List.of("booking:notification:read")
        ));
        var response = authorizedGet(SNAPSHOT_PATH);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.bodyText())
                .contains("\"bookingId\":\"" + BOOKING_ID + "\"")
                .contains("\"customerId\":\"" + CUSTOMER_ID + "\"")
                .contains("\"eventId\":\"" + EVENT_ID + "\"")
                .contains("\"status\":\"PENDING_PAYMENT\"")
                .doesNotContain("totalAmount")
                .doesNotContain("lines")
                .doesNotContain("paymentReference")
                .doesNotContain("currency")
                .doesNotContain("expiresAt")
                .doesNotContain("cancelReason");
    }

    @Test
    void returns404ForAnUnknownBooking() {
        Mockito.when(jwtDecoder.decode(TOKEN)).thenReturn(jwt(
                "service-account-notification-service-m2m",
                "notification-service-m2m",
                List.of("booking-service"),
                List.of("booking:notification:read")
        ));
        var response = authorizedGet(MISSING_PATH);
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.bodyText()).contains("\"code\":\"BOOKING_NOT_FOUND\"");
    }

    @Test
    void rejectsRequestsWithoutAJwt() {
        assertThat(plainGet(SNAPSHOT_PATH).statusCode()).isEqualTo(401);
    }

    @Test
    void rejectsAnInvalidJwt() {
        Mockito.when(jwtDecoder.decode(anyString()))
                .thenThrow(new BadJwtException("invalid token"));
        assertThat(authorizedGet(SNAPSHOT_PATH).statusCode()).isEqualTo(401);
    }

    @Test
    void rejectsAValidJwtWithoutTheNotificationRole() {
        Mockito.when(jwtDecoder.decode(TOKEN)).thenReturn(jwt(
                "service-account-notification-service-m2m",
                "notification-service-m2m",
                List.of("booking-service"),
                List.of("some-other-role")
        ));
        assertThat(authorizedGet(SNAPSHOT_PATH).statusCode()).isEqualTo(403);
    }

    @Test
    void rejectsAnotherServiceClientEvenWithTheRole() {
        Mockito.when(jwtDecoder.decode(TOKEN)).thenReturn(jwt(
                "service-account-booking-service-m2m",
                "booking-service-m2m",
                List.of("booking-service"),
                List.of("booking:notification:read")
        ));
        assertThat(authorizedGet(SNAPSHOT_PATH).statusCode()).isEqualTo(403);
    }

    @Test
    void rejectsATokenWithTheWrongAudience() {
        Mockito.when(jwtDecoder.decode(TOKEN)).thenReturn(jwt(
                "service-account-notification-service-m2m",
                "notification-service-m2m",
                List.of("customer-api"),
                List.of("booking:notification:read")
        ));
        assertThat(authorizedGet(SNAPSHOT_PATH).statusCode()).isEqualTo(403);
    }

    @Test
    void keepsTheExistingUserEndpointsBehaviourUnchanged() {
        Mockito.when(jwtDecoder.decode(TOKEN)).thenReturn(jwt(
        CUSTOMER_ID.toString(),
        "ticketflow-frontend",
        List.of("booking-service"),
        List.of("CUSTOMER")
));
        var owned = authorizedGet("/api/v1/bookings/" + BOOKING_ID);
        assertThat(owned.statusCode()).isEqualTo(200);
        assertThat(owned.bodyText())
                .contains("\"id\":\"" + BOOKING_ID + "\"")
                .contains("\"totalAmount\":300.00");
        assertThat(plainGet("/api/v1/bookings/" + BOOKING_ID).statusCode())
                .isEqualTo(401);
    }
@Test
void rejectsDirectNotificationAuthorityWithoutValidatedRealmRole() {

    Mockito.when(jwtDecoder.decode(TOKEN)).thenReturn(jwt(
            "service-account-notification-service-m2m",
            "notification-service-m2m",
            List.of("booking-service"),
            List.of("BOOKING_NOTIFICATION_READ")
    ));

    assertThat(authorizedGet(SNAPSHOT_PATH).statusCode())
            .isEqualTo(403);
}

@Test
void rejectsBookingScopeUsedAsAudience() {

    Mockito.when(jwtDecoder.decode(TOKEN)).thenReturn(jwt(
            "service-account-notification-service-m2m",
            "notification-service-m2m",
            List.of("booking-api"),
            List.of("booking:notification:read")
    ));

    assertThat(authorizedGet(SNAPSHOT_PATH).statusCode())
            .isEqualTo(403);
}

    private Response authorizedGet(String path) {
        return send(HttpRequest.newBuilder(URI.create(url(path)))
                .header("Authorization", "Bearer " + TOKEN)
                .GET()
                .build());
    }

    private Response plainGet(String path) {
        return send(HttpRequest.newBuilder(URI.create(url(path))).GET().build());
    }

    private Response send(HttpRequest request) {
        try (var client = HttpClient.newHttpClient()) {
            var raw = client.send(request, HttpResponse.BodyHandlers.ofString());
            return new Response(raw.statusCode(), raw.body());
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private record Response(int status, String body) {
        int statusCode() {
            return status;
        }

        String bodyText() {
            return body;
        }
    }

    private static Jwt jwt(String subject, String authorizedParty,
                           List<String> audiences, List<String> realmRoles) {
        return Jwt.withTokenValue(TOKEN)
                .header("alg", "none")
                .claim("sub", subject)
                .claim("azp", authorizedParty)
                .claim("aud", audiences)
                .claim("realm_access", Map.of("roles", realmRoles))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
    }
}
