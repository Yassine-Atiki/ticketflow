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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * HTTP contract and security matrix of
 * GET /api/v1/internal/events/{eventId}/bookings?status=CONFIRMED&page=0&size=50,
 * including pagination, stable ordering, exclusion rules, parameter validation and the
 * non-regression of the first notification snapshot endpoint and of user endpoints.
 * The JWT decoder is mocked; signature/issuer/expiration stay covered in production by the
 * resource server, and the audience is also verified by the authorities converter.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BookingEventBookingsHttpTest {

    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final UUID OTHER_EVENT_ID = UUID.randomUUID();
    private static final UUID CUSTOMER_A = UUID.randomUUID();
    private static final UUID CUSTOMER_B = UUID.randomUUID();
    private static final UUID CUSTOMER_C = UUID.randomUUID();
    private static final UUID CUSTOMER_OTHER = UUID.randomUUID();
    private static final UUID TIER_ID = UUID.randomUUID();
    private static final UUID OLDEST_CONFIRMED = UUID.randomUUID();
    private static final UUID MIDDLE_CONFIRMED = UUID.randomUUID();
    private static final UUID NEWEST_CONFIRMED = UUID.randomUUID();
    private static final UUID PENDING_BOOKING = UUID.randomUUID();
    private static final UUID EXPIRED_BOOKING = UUID.randomUUID();
    private static final UUID CANCELLED_BOOKING = UUID.randomUUID();
    private static final UUID OTHER_EVENT_CONFIRMED = UUID.randomUUID();
    private static final String TOKEN = "notification-m2m-test-token";
    private static final String BASE_PATH = "/api/v1/internal/events/" + EVENT_ID + "/bookings";
    private static final Instant BASE_TIME = Instant.parse("2026-12-20T10:00:00Z");

    @LocalServerPort
    private int port;

    @Autowired
    private BookingRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @BeforeEach
    void seedBookings() {
        jdbc.update("DELETE FROM booking_line");
        repository.deleteAll();
        saveBooking(OLDEST_CONFIRMED, CUSTOMER_A, EVENT_ID, BASE_TIME);
        saveBooking(MIDDLE_CONFIRMED, CUSTOMER_B, EVENT_ID, BASE_TIME.plusSeconds(600));
        saveBooking(NEWEST_CONFIRMED, CUSTOMER_C, EVENT_ID, BASE_TIME.plusSeconds(1200));
        saveBooking(PENDING_BOOKING, CUSTOMER_A, EVENT_ID, BASE_TIME.plusSeconds(60));
        saveBooking(EXPIRED_BOOKING, CUSTOMER_B, EVENT_ID, BASE_TIME.plusSeconds(120));
        saveBooking(CANCELLED_BOOKING, CUSTOMER_C, EVENT_ID, BASE_TIME.plusSeconds(180));
        saveBooking(OTHER_EVENT_CONFIRMED, CUSTOMER_OTHER, OTHER_EVENT_ID,
                BASE_TIME.plusSeconds(300));
        // Only still-pending bookings with a future hold can transition with the existing
        // repository methods; expired and cancelled rows are shaped directly for read coverage.
        repository.confirmIfPendingAndNotExpired(OLDEST_CONFIRMED, "pay-oldest", BASE_TIME);
        repository.confirmIfPendingAndNotExpired(MIDDLE_CONFIRMED, "pay-middle",
                BASE_TIME.plusSeconds(600));
        repository.confirmIfPendingAndNotExpired(NEWEST_CONFIRMED, "pay-newest",
                BASE_TIME.plusSeconds(1200));
        repository.confirmIfPendingAndNotExpired(OTHER_EVENT_CONFIRMED, "pay-other",
                BASE_TIME.plusSeconds(300));
        jdbc.update("UPDATE booking SET status = 'EXPIRED' WHERE id = ?", EXPIRED_BOOKING);
        jdbc.update("UPDATE booking SET status = 'CANCELLED' WHERE id = ?", CANCELLED_BOOKING);
    }

    private void saveBooking(UUID bookingId, UUID customerId, UUID eventId, Instant createdAt) {
        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(TIER_ID, 1, new BigDecimal("150.00"))),
                new BigDecimal("150.00"),
                "MAD"
        );
        repository.saveAndFlush(new Booking(
                bookingId, customerId, eventId,
                "event-bookings-" + UUID.randomUUID(),
                quote, createdAt, createdAt.plusSeconds(3600)
        ));
    }

    @Test
    void returnsOnlyTheConfirmedBookingsOfTheRequestedEvent() {
        authorizeNotificationClient();
        var response = authorizedGet(BASE_PATH + "?status=CONFIRMED&page=0&size=50");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.bodyText())
                .contains("\"bookingId\":\"" + OLDEST_CONFIRMED + "\"")
                .contains("\"bookingId\":\"" + MIDDLE_CONFIRMED + "\"")
                .contains("\"bookingId\":\"" + NEWEST_CONFIRMED + "\"")
                .contains("\"totalElements\":3")
                .contains("\"totalPages\":1")
                .doesNotContain(PENDING_BOOKING.toString())
                .doesNotContain(EXPIRED_BOOKING.toString())
                .doesNotContain(CANCELLED_BOOKING.toString())
                .doesNotContain(OTHER_EVENT_CONFIRMED.toString())
                .doesNotContain("totalAmount")
                .doesNotContain("lines")
                .doesNotContain("paymentReference")
                .doesNotContain("currency")
                .doesNotContain("expiresAt");
    }

    @Test
    void paginatesWithTheStableCreatedAtThenIdOrdering() {
        authorizeNotificationClient();
        var firstPage = authorizedGet(BASE_PATH + "?status=CONFIRMED&page=0&size=2");
        assertThat(firstPage.statusCode()).isEqualTo(200);
        assertThat(firstPage.bodyText())
                .contains("\"bookingId\":\"" + NEWEST_CONFIRMED + "\"")
                .contains("\"bookingId\":\"" + MIDDLE_CONFIRMED + "\"")
                .doesNotContain(OLDEST_CONFIRMED.toString())
                .contains("\"totalElements\":3")
                .contains("\"totalPages\":2")
                .contains("\"page\":0")
                .contains("\"size\":2");
        var secondPage = authorizedGet(BASE_PATH + "?status=CONFIRMED&page=1&size=2");
        assertThat(secondPage.statusCode()).isEqualTo(200);
        assertThat(secondPage.bodyText())
                .contains("\"bookingId\":\"" + OLDEST_CONFIRMED + "\"")
                .doesNotContain(NEWEST_CONFIRMED.toString())
                .doesNotContain(MIDDLE_CONFIRMED.toString());
    }

    @Test
    void returnsAnEmptyPageWhenNothingMatches() {
        authorizeNotificationClient();
        var response = authorizedGet("/api/v1/internal/events/" + UUID.randomUUID()
                + "/bookings?status=CONFIRMED&page=0&size=50");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.bodyText())
                .contains("\"content\":[]")
                .contains("\"totalElements\":0")
                .contains("\"totalPages\":0");
    }

    @Test
    void rejectsInvalidSearchParameters() {
        authorizeNotificationClient();
        for (String invalid : new String[]{
                "?status=BOGUS&page=0&size=50",
                "?status=&page=0&size=50",
                "?page=0&size=50",
                "?status=PENDING_PAYMENT&page=0&size=50",
                "?status=CONFIRMED&page=-1&size=50",
                "?status=CONFIRMED&page=0&size=0",
                "?status=CONFIRMED&page=0&size=51"
        }) {
            var response = authorizedGet(BASE_PATH + invalid);
            assertThat(response.statusCode()).as(invalid).isEqualTo(400);
            assertThat(response.bodyText()).as(invalid).contains("\"code\":\"VALIDATION_ERROR\"");
        }
    }

    @Test
    void rejectsRequestsWithoutAJwt() {
        assertThat(plainGet(BASE_PATH + "?status=CONFIRMED&page=0&size=50").statusCode())
                .isEqualTo(401);
    }

    @Test
    void rejectsAValidJwtWithoutTheNotificationRole() {
        Mockito.when(jwtDecoder.decode(TOKEN)).thenReturn(jwt(
                "service-account-notification-service-m2m",
                "notification-service-m2m",
                List.of("booking-service"),
                List.of("some-other-role")
        ));
        assertThat(authorizedGet(BASE_PATH + "?status=CONFIRMED&page=0&size=50").statusCode())
                .isEqualTo(403);
    }

    @Test
    void rejectsAnotherServiceClientEvenWithTheRole() {
        Mockito.when(jwtDecoder.decode(TOKEN)).thenReturn(jwt(
                "service-account-booking-service-m2m",
                "booking-service-m2m",
                List.of("booking-service"),
                List.of("booking:notification:read")
        ));
        assertThat(authorizedGet(BASE_PATH + "?status=CONFIRMED&page=0&size=50").statusCode())
                .isEqualTo(403);
    }

    @Test
    void rejectsATokenWithTheWrongAudience() {
        Mockito.when(jwtDecoder.decode(TOKEN)).thenReturn(jwt(
                "service-account-notification-service-m2m",
                "notification-service-m2m",
                List.of("customer-api"),
                List.of("booking:notification:read")
        ));
        assertThat(authorizedGet(BASE_PATH + "?status=CONFIRMED&page=0&size=50").statusCode())
                .isEqualTo(403);
    }

    @Test
    void keepsTheFirstNotificationEndpointAndUserEndpointsUnchanged() {
        authorizeNotificationClient();
        var snapshot = authorizedGet("/api/v1/internal/bookings/" + NEWEST_CONFIRMED
                + "/notification-snapshot");
        assertThat(snapshot.statusCode()).isEqualTo(200);
        assertThat(snapshot.bodyText())
                .contains("\"bookingId\":\"" + NEWEST_CONFIRMED + "\"")
                .contains("\"status\":\"CONFIRMED\"")
                .doesNotContain("totalAmount");
        Mockito.when(jwtDecoder.decode(TOKEN)).thenReturn(jwt(
        CUSTOMER_C.toString(),
        "ticketflow-frontend",
        List.of("booking-service"),
        List.of("CUSTOMER")
));
        var owned = authorizedGet("/api/v1/bookings/" + NEWEST_CONFIRMED);
        assertThat(owned.statusCode()).isEqualTo(200);
        assertThat(owned.bodyText())
                .contains("\"id\":\"" + NEWEST_CONFIRMED + "\"")
                .contains("\"totalAmount\":150.00");
        assertThat(plainGet("/api/v1/bookings/" + NEWEST_CONFIRMED).statusCode()).isEqualTo(401);
        assertThat(send(HttpRequest.newBuilder(URI.create(url("/api/v1/bookings")))
                .POST(HttpRequest.BodyPublishers.noBody()).build()).statusCode()).isEqualTo(401);
    }

    @Test
    void protectsCancellationRecipientsEndpoint() {

        String path = "/api/v1/internal/events/"
                + UUID.randomUUID()
                + "/cancellations/"
                + UUID.randomUUID()
                + "/recipients";

        assertThat(plainGet(path).statusCode())
                .isEqualTo(401);

        Mockito.when(jwtDecoder.decode(TOKEN)).thenReturn(jwt(
                CUSTOMER_C.toString(),
                "ticketflow-frontend",
                List.of("booking-service"),
                List.of("CUSTOMER")
        ));

        assertThat(authorizedGet(path).statusCode())
                .isEqualTo(403);

        Mockito.when(jwtDecoder.decode(TOKEN)).thenReturn(jwt(
                "wrong-service-account",
                "another-client",
                List.of("booking-service"),
                List.of("booking:notification:read")
        ));

        assertThat(authorizedGet(path).statusCode())
                .isEqualTo(403);

        Mockito.when(jwtDecoder.decode(TOKEN)).thenReturn(jwt(
                "service-account-notification-service-m2m",
                "notification-service-m2m",
                List.of("customer-service"),
                List.of("booking:notification:read")
        ));

        assertThat(authorizedGet(path).statusCode())
                .isEqualTo(403);

        Mockito.when(jwtDecoder.decode(TOKEN)).thenReturn(jwt(
                "service-account-notification-service-m2m",
                "notification-service-m2m",
                List.of("booking-service"),
                List.of()
        ));

        assertThat(authorizedGet(path).statusCode())
                .isEqualTo(403);

        authorizeNotificationClient();

        // A 400 proves that the authorized request reaches
        // the controller's pagination validation without database access.
        assertThat(authorizedGet(path + "?size=51").statusCode())
                .isEqualTo(400);
    }

    private void authorizeNotificationClient() {
        Mockito.when(jwtDecoder.decode(TOKEN)).thenReturn(jwt(
                "service-account-notification-service-m2m",
                "notification-service-m2m",
                List.of("booking-service"),
                List.of("booking:notification:read")
        ));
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

    private record Response(int status, String body) {
        int statusCode() {
            return status;
        }

        String bodyText() {
            return body;
        }
    }
}
