package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.client.BookingNotificationClient;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * End-to-end Feign + OAuth2 behaviour against simulated Booking and Keycloak HTTP servers:
 * field mapping, unknown booking, incomplete response, 401/403/503 failures, read timeout,
 * token acquisition, token reuse and bearer transmission. No email provider is involved.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "notification.booking.enabled=true",
        "spring.security.oauth2.client.registration.notification-booking-m2m.provider=keycloak",
        "spring.security.oauth2.client.registration.notification-booking-m2m.client-id=notification-service-m2m",
        "spring.security.oauth2.client.registration.notification-booking-m2m.client-secret=test-secret",
        "spring.security.oauth2.client.registration.notification-booking-m2m.authorization-grant-type=client_credentials",
        "spring.security.oauth2.client.registration.notification-booking-m2m.client-authentication-method=client_secret_basic",
        "spring.security.oauth2.client.registration.notification-booking-m2m.scope[0]=booking-api",
        "spring.security.oauth2.client.registration.notification-booking-m2m.scope[1]=roles",
        "spring.security.oauth2.client.provider.keycloak.token-uri=http://127.0.0.1:1/token"
})
class BookingNotificationHttpTest {

    private static final UUID BOOKING_ID = UUID.randomUUID();
    private static final UUID CUSTOMER_ID = UUID.randomUUID();
    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final UUID MISSING_STATUS_BOOKING_ID = UUID.randomUUID();
    private static final UUID MISMATCHED_BOOKING_ID = UUID.randomUUID();
    private static final UUID EXPIRED_BOOKING_ID = UUID.randomUUID();
    private static final UUID UNAUTHORIZED_BOOKING_ID = UUID.randomUUID();
    private static final UUID FORBIDDEN_BOOKING_ID = UUID.randomUUID();
    private static final UUID UNAVAILABLE_BOOKING_ID = UUID.randomUUID();
    private static final UUID SLOW_BOOKING_ID = UUID.randomUUID();
    private static final String TEST_ACCESS_TOKEN = "notification-m2m-test-token";
    private static final UUID LISTING_EVENT_ID = UUID.randomUUID();
    private static final UUID LISTING_NEWEST_BOOKING = UUID.randomUUID();
    private static final UUID LISTING_MIDDLE_BOOKING = UUID.randomUUID();
    private static final UUID LISTING_OLDEST_BOOKING = UUID.randomUUID();
    private static final UUID LISTING_EMPTY_EVENT_ID = UUID.randomUUID();
    private static final UUID LISTING_INCOMPLETE_EVENT_ID = UUID.randomUUID();
    private static final UUID LISTING_INCONSISTENT_EVENT_ID = UUID.randomUUID();
    private static final UUID LISTING_UNEXPECTED_STATUS_EVENT_ID = UUID.randomUUID();
    private static final UUID LISTING_DUPLICATE_EVENT_ID = UUID.randomUUID();
    private static final UUID LISTING_UNAUTHORIZED_EVENT_ID = UUID.randomUUID();
    private static final UUID LISTING_FORBIDDEN_EVENT_ID = UUID.randomUUID();
    private static final UUID LISTING_UNAVAILABLE_EVENT_ID = UUID.randomUUID();
    private static final UUID LISTING_SLOW_EVENT_ID = UUID.randomUUID();
    private static final AtomicInteger TOKEN_REQUESTS = new AtomicInteger();
    private static HttpServer server;

    @Autowired
    private BookingNotificationClient bookingClient;

    @Autowired
    private BookingNotificationLookup lookup;

    @DynamicPropertySource
    static void configureSimulatedServers(DynamicPropertyRegistry registry) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        // A small pool keeps the simulated slow endpoint from blocking the other requests.
        server.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(4));
        server.createContext("/token", exchange -> {
            try (exchange) {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String expectedAuthorization = "Basic " + java.util.Base64.getEncoder()
                        .encodeToString("notification-service-m2m:test-secret"
                                .getBytes(StandardCharsets.UTF_8));
                List<String> parameters = List.of(body.split("&"));
                if (!"POST".equals(exchange.getRequestMethod())
                        || !parameters.contains("grant_type=client_credentials")
                        || !body.contains("booking-api")
                        || !expectedAuthorization.equals(
                        exchange.getRequestHeaders().getFirst("Authorization"))) {
                    sendJson(exchange, 400, "{\"error\":\"invalid_request\"}");
                    return;
                }
                TOKEN_REQUESTS.incrementAndGet();
                sendJson(exchange, 200, """
                        {"access_token":"%s","token_type":"Bearer","expires_in":3600}
                        """.formatted(TEST_ACCESS_TOKEN));
            }
        });
        server.createContext("/api/v1/internal/bookings/", exchange -> {
            try (exchange) {
                if (!List.of("Bearer " + TEST_ACCESS_TOKEN).equals(
                        exchange.getRequestHeaders().get("Authorization"))) {
                    sendJson(exchange, 401, "{\"code\":\"UNAUTHORIZED\"}");
                    return;
                }
                String path = exchange.getRequestURI().getPath();
                String prefix = "/api/v1/internal/bookings/";
                String suffix = "/notification-snapshot";
                UUID bookingId = UUID.fromString(path.substring(
                        prefix.length(), path.indexOf(suffix)));
                if (BOOKING_ID.equals(bookingId)) {
                    sendJson(exchange, 200, snapshot(bookingId, "CONFIRMED"));
                } else if (EXPIRED_BOOKING_ID.equals(bookingId)) {
                    sendJson(exchange, 200, snapshot(bookingId, "EXPIRED"));
                } else if (MISSING_STATUS_BOOKING_ID.equals(bookingId)) {
                    sendJson(exchange, 200, """
                            {"bookingId":"%s","customerId":"%s","eventId":"%s"}
                            """.formatted(bookingId, CUSTOMER_ID, EVENT_ID));
                } else if (MISMATCHED_BOOKING_ID.equals(bookingId)) {
                    // Simulates a Booking response that does not echo the requested booking.
                    sendJson(exchange, 200, snapshot(BOOKING_ID, "CONFIRMED"));
                } else if (UNAUTHORIZED_BOOKING_ID.equals(bookingId)) {
                    sendJson(exchange, 401, "{\"code\":\"UNAUTHORIZED\"}");
                } else if (FORBIDDEN_BOOKING_ID.equals(bookingId)) {
                    sendJson(exchange, 403, "{\"code\":\"FORBIDDEN\"}");
                } else if (UNAVAILABLE_BOOKING_ID.equals(bookingId)) {
                    sendJson(exchange, 503, "{\"code\":\"UNAVAILABLE\"}");
                } else if (SLOW_BOOKING_ID.equals(bookingId)) {
                    try {
                        Thread.sleep(1500);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                    sendJson(exchange, 200, snapshot(bookingId, "CONFIRMED"));
                } else {
                    sendJson(exchange, 404, "{\"code\":\"BOOKING_NOT_FOUND\"}");
                }
            }
        });
        server.createContext("/api/v1/internal/events/", exchange -> {
            try (exchange) {
                if (!List.of("Bearer " + TEST_ACCESS_TOKEN).equals(
                        exchange.getRequestHeaders().get("Authorization"))) {
                    sendJson(exchange, 401, "{\"code\":\"UNAUTHORIZED\"}");
                    return;
                }
                String path = exchange.getRequestURI().getPath();
                String prefix = "/api/v1/internal/events/";
                String suffix = "/bookings";
                UUID eventId = UUID.fromString(path.substring(
                        prefix.length(), path.indexOf(suffix)));
                var parameters = java.util.Arrays.stream(
                                exchange.getRequestURI().getRawQuery().split("&"))
                        .map(parameter -> parameter.split("=", 2))
                        .collect(java.util.stream.Collectors.toMap(
                                parts -> parts[0], parts -> parts[1]));
                if (!"CONFIRMED".equals(parameters.get("status"))) {
                    sendJson(exchange, 400, "{\"code\":\"VALIDATION_ERROR\"}");
                    return;
                }
                int page = Integer.parseInt(parameters.get("page"));
                int size = Integer.parseInt(parameters.get("size"));
                if (LISTING_EVENT_ID.equals(eventId)) {
                    var ordered = List.of(LISTING_NEWEST_BOOKING, LISTING_MIDDLE_BOOKING,
                            LISTING_OLDEST_BOOKING);
                    var slice = ordered.subList(page * size, Math.min(ordered.size(),
                            (page + 1) * size));
                    StringBuilder json = new StringBuilder("{\"content\":[");
                    for (UUID bookingId : slice) {
                        if (json.length() > "{\"content\":[".length()) {
                            json.append(',');
                        }
                        json.append("{\"bookingId\":\"").append(bookingId)
                                .append("\",\"customerId\":\"").append(CUSTOMER_ID)
                                .append("\",\"status\":\"CONFIRMED\"}");
                    }
                    json.append("],\"page\":").append(page)
                            .append(",\"size\":").append(size)
                            .append(",\"totalElements\":3")
                            .append(",\"totalPages\":").append(size >= 3 ? 1 : 2)
                            .append('}');
                    sendJson(exchange, 200, json.toString());
                } else if (LISTING_EMPTY_EVENT_ID.equals(eventId)) {
                    sendJson(exchange, 200,
                            "{\"content\":[],\"page\":" + page + ",\"size\":" + size
                                    + ",\"totalElements\":0,\"totalPages\":0}");
                } else if (LISTING_INCOMPLETE_EVENT_ID.equals(eventId)) {
                    sendJson(exchange, 200,
                            "{\"content\":[{\"bookingId\":\"" + LISTING_NEWEST_BOOKING
                                    + "\",\"customerId\":\"" + CUSTOMER_ID
                                    + "\",\"status\":\"CONFIRMED\"}]}");
                } else if (LISTING_INCONSISTENT_EVENT_ID.equals(eventId)) {
                    sendJson(exchange, 200,
                            "{\"content\":[],\"page\":7,\"size\":" + size
                                    + ",\"totalElements\":0,\"totalPages\":0}");
                } else if (LISTING_UNEXPECTED_STATUS_EVENT_ID.equals(eventId)) {
                    sendJson(exchange, 200,
                            "{\"content\":[{\"bookingId\":\"" + LISTING_NEWEST_BOOKING
                                    + "\",\"customerId\":\"" + CUSTOMER_ID
                                    + "\",\"status\":\"CANCELLED\"}],\"page\":0,\"size\":"
                                    + size + ",\"totalElements\":1,\"totalPages\":1}");
                } else if (LISTING_DUPLICATE_EVENT_ID.equals(eventId)) {
                    sendJson(exchange, 200,
                            "{\"content\":[{\"bookingId\":\"" + LISTING_NEWEST_BOOKING
                                    + "\",\"customerId\":\"" + CUSTOMER_ID
                                    + "\",\"status\":\"CONFIRMED\"},{\"bookingId\":\""
                                    + LISTING_NEWEST_BOOKING + "\",\"customerId\":\"" + CUSTOMER_ID
                                    + "\",\"status\":\"CONFIRMED\"}],\"page\":0,\"size\":2"
                                    + ",\"totalElements\":2,\"totalPages\":1}");
                } else if (LISTING_UNAUTHORIZED_EVENT_ID.equals(eventId)) {
                    sendJson(exchange, 401, "{\"code\":\"UNAUTHORIZED\"}");
                } else if (LISTING_FORBIDDEN_EVENT_ID.equals(eventId)) {
                    sendJson(exchange, 403, "{\"code\":\"FORBIDDEN\"}");
                } else if (LISTING_UNAVAILABLE_EVENT_ID.equals(eventId)) {
                    sendJson(exchange, 503, "{\"code\":\"UNAVAILABLE\"}");
                } else if (LISTING_SLOW_EVENT_ID.equals(eventId)) {
                    try {
                        Thread.sleep(1500);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                    sendJson(exchange, 200,
                            "{\"content\":[],\"page\":0,\"size\":" + size
                                    + ",\"totalElements\":0,\"totalPages\":0}");
                } else {
                    sendJson(exchange, 200,
                            "{\"content\":[],\"page\":0,\"size\":" + size
                                    + ",\"totalElements\":0,\"totalPages\":0}");
                }
            }
        });
        server.start();
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        registry.add("notification.booking.base-url", () -> baseUrl);
        registry.add("spring.cloud.openfeign.client.config.notificationBookingClient.connectTimeout",
                () -> "200");
        registry.add("spring.cloud.openfeign.client.config.notificationBookingClient.readTimeout",
                () -> "300");
        registry.add("spring.security.oauth2.client.provider.keycloak.token-uri",
                () -> baseUrl + "/token");
    }

    @AfterAll
    static void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void mapsTheFourValidatedFieldsOverHttp() {
        var snapshot = lookup.findSnapshot(BOOKING_ID).orElseThrow();
        assertThat(snapshot.bookingId()).isEqualTo(BOOKING_ID);
        assertThat(snapshot.customerId()).isEqualTo(CUSTOMER_ID);
        assertThat(snapshot.eventId()).isEqualTo(EVENT_ID);
        assertThat(snapshot.status()).isEqualTo("CONFIRMED");
        assertThat(lookup.confirmedBooking(BOOKING_ID)).isTrue();
    }

    @Test
    void neverTreatsAnUnknownBookingAsConfirmed() {
        assertThat(lookup.findSnapshot(UUID.randomUUID())).isEmpty();
        assertThat(lookup.confirmedBooking(UUID.randomUUID())).isFalse();
    }

    @Test
    void rejectsAnIncompleteSnapshotAsARetryableFailure() {
        assertThatThrownBy(() -> lookup.findSnapshot(MISSING_STATUS_BOOKING_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("incomplete");
        assertThatThrownBy(() -> lookup.confirmedBooking(MISSING_STATUS_BOOKING_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("incomplete");
    }

    @Test
    void rejectsASnapshotThatDoesNotEchoTheRequestedBooking() {
        assertThatThrownBy(() -> lookup.findSnapshot(MISMATCHED_BOOKING_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("does not match");
        assertThatThrownBy(() -> lookup.confirmedBooking(MISMATCHED_BOOKING_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("does not match");
    }

    @Test
    void onlyTreatsTheConfirmedStatusAsConfirmed() {
        assertThat(lookup.findSnapshot(EXPIRED_BOOKING_ID)).isPresent();
        assertThat(lookup.confirmedBooking(EXPIRED_BOOKING_ID)).isFalse();
    }

    @Test
    void wrapsAuthorizationAndAvailabilityFailuresAsRetryableErrors() {
        for (UUID bookingId : List.of(
                UNAUTHORIZED_BOOKING_ID, FORBIDDEN_BOOKING_ID, UNAVAILABLE_BOOKING_ID)) {
            assertThatThrownBy(() -> lookup.findSnapshot(bookingId))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Booking notification snapshot lookup failed");
            assertThatThrownBy(() -> lookup.confirmedBooking(bookingId))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Booking notification snapshot lookup failed");
        }
    }

    @Test
    void wrapsAReadTimeoutAsARetryableErrorInsteadOfAssumingConfirmation() {
        assertThatThrownBy(() -> lookup.findSnapshot(SLOW_BOOKING_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Booking notification snapshot lookup failed");
        assertThatThrownBy(() -> lookup.confirmedBooking(SLOW_BOOKING_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Booking notification snapshot lookup failed");
    }

    @Test
    void obtainsTheTokenOnceAndSendsItOnEveryBookingCall() {
        int tokensBefore = TOKEN_REQUESTS.get();
        assertThat(bookingClient.findNotificationSnapshot(BOOKING_ID).status()).isEqualTo("CONFIRMED");
        assertThat(bookingClient.findNotificationSnapshot(EXPIRED_BOOKING_ID).status())
                .isEqualTo("EXPIRED");
        assertThat(TOKEN_REQUESTS.get()).isEqualTo(tokensBefore + 1);
        assertThat(bookingClient.findNotificationSnapshot(BOOKING_ID).status())
                .isEqualTo("CONFIRMED");
        assertThat(TOKEN_REQUESTS.get()).isEqualTo(tokensBefore + 1);
        assertThat(lookup.confirmedBookings(LISTING_EVENT_ID, 0, 50)).hasSize(3);
        assertThat(TOKEN_REQUESTS.get()).isEqualTo(tokensBefore + 1);
    }

    @Test
    void listsConfirmedEventBookingsAcrossPagesWithStableOrdering() {
        var firstPage = lookup.confirmedBookings(LISTING_EVENT_ID, 0, 2);
        assertThat(firstPage).hasSize(2);
        assertThat(firstPage.get(0).bookingId()).isEqualTo(LISTING_NEWEST_BOOKING);
        assertThat(firstPage.get(1).bookingId()).isEqualTo(LISTING_MIDDLE_BOOKING);
        assertThat(firstPage).allSatisfy(summary -> {
            assertThat(summary.customerId()).isEqualTo(CUSTOMER_ID);
            assertThat(summary.status()).isEqualTo("CONFIRMED");
        });
        var secondPage = lookup.confirmedBookings(LISTING_EVENT_ID, 1, 2);
        assertThat(secondPage).hasSize(1);
        assertThat(secondPage.get(0).bookingId()).isEqualTo(LISTING_OLDEST_BOOKING);
        var fullPage = lookup.confirmedBookings(LISTING_EVENT_ID, 0, 50);
        assertThat(fullPage).hasSize(3);
    }

    @Test
    void acceptsAnEmptyListingPageWithoutAssumingBookings() {
        assertThat(lookup.confirmedBookings(LISTING_EMPTY_EVENT_ID, 0, 50)).isEmpty();
    }

    @Test
    void rejectsIncompleteListingResponsesOverHttp() {
        assertThatThrownBy(() -> lookup.confirmedBookings(LISTING_INCOMPLETE_EVENT_ID, 0, 50))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("incomplete");
    }

    @Test
    void rejectsInconsistentListingMetadataOverHttp() {
        assertThatThrownBy(() -> lookup.confirmedBookings(LISTING_INCONSISTENT_EVENT_ID, 0, 50))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("inconsistent");
    }

    @Test
    void rejectsUnexpectedListingStatusesOverHttp() {
        assertThatThrownBy(() -> lookup.confirmedBookings(
                LISTING_UNEXPECTED_STATUS_EVENT_ID, 0, 50))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unexpected booking status");
    }

    @Test
    void rejectsDuplicateBookingIdsInsideOnePageOverHttp() {
        assertThatThrownBy(() -> lookup.confirmedBookings(LISTING_DUPLICATE_EVENT_ID, 0, 2))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("duplicate booking");
    }

    @Test
    void wrapsListingHttpFailuresAndTimeoutsAsRetryableErrors() {
        for (UUID eventId : List.of(
                LISTING_UNAUTHORIZED_EVENT_ID, LISTING_FORBIDDEN_EVENT_ID,
                LISTING_UNAVAILABLE_EVENT_ID, LISTING_SLOW_EVENT_ID)) {
            assertThatThrownBy(() -> lookup.confirmedBookings(eventId, 0, 50))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Booking event bookings lookup failed");
        }
    }

    private static String snapshot(UUID bookingId, String status) {
        return """
                {"bookingId":"%s","customerId":"%s","eventId":"%s","status":"%s"}
                """.formatted(bookingId, CUSTOMER_ID, EVENT_ID, status);
    }

    private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
    }
}
