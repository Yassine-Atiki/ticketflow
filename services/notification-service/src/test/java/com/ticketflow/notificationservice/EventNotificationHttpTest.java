package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.client.EventNotificationClient;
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
 * End-to-end Feign + OAuth2 behaviour against simulated Event and Keycloak HTTP servers:
 * field and UTC-date mapping, the four validated statuses, venue mapping, unknown event,
 * mismatched eventId, incomplete response, unknown status, incoherent dates, 401/403/503,
 * read timeout, token acquisition/reuse and bearer transmission. No email provider,
 * Kafka consumer or database row is involved.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "notification.event.enabled=true",
        "spring.security.oauth2.client.registration.notification-event-m2m.provider=keycloak",
        "spring.security.oauth2.client.registration.notification-event-m2m.client-id=notification-service-m2m",
        "spring.security.oauth2.client.registration.notification-event-m2m.client-secret=test-secret",
        "spring.security.oauth2.client.registration.notification-event-m2m.authorization-grant-type=client_credentials",
        "spring.security.oauth2.client.registration.notification-event-m2m.client-authentication-method=client_secret_basic",
        "spring.security.oauth2.client.registration.notification-event-m2m.scope[0]=event-api",
        "spring.security.oauth2.client.registration.notification-event-m2m.scope[1]=roles",
        "spring.security.oauth2.client.provider.keycloak.token-uri=http://127.0.0.1:1/token"
})
class EventNotificationHttpTest {

    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final UUID DRAFT_EVENT_ID = UUID.randomUUID();
    private static final UUID CLOSED_EVENT_ID = UUID.randomUUID();
    private static final UUID CANCELLED_EVENT_ID = UUID.randomUUID();
    private static final UUID CANCELLATION_PENDING_EVENT_ID = UUID.randomUUID();
    private static final UUID MISMATCHED_EVENT_ID = UUID.randomUUID();
    private static final UUID INCOMPLETE_EVENT_ID = UUID.randomUUID();
    private static final UUID UNKNOWN_STATUS_EVENT_ID = UUID.randomUUID();
    private static final UUID INCOHERENT_DATES_EVENT_ID = UUID.randomUUID();
    private static final UUID UNAUTHORIZED_EVENT_ID = UUID.randomUUID();
    private static final UUID FORBIDDEN_EVENT_ID = UUID.randomUUID();
    private static final UUID UNAVAILABLE_EVENT_ID = UUID.randomUUID();
    private static final UUID SLOW_EVENT_ID = UUID.randomUUID();
    private static final String TEST_ACCESS_TOKEN = "notification-m2m-test-token";
    private static final AtomicInteger TOKEN_REQUESTS = new AtomicInteger();
    private static HttpServer server;

    @Autowired
    private EventNotificationClient eventClient;

    @Autowired
    private EventNotificationLookup lookup;

    @DynamicPropertySource
    static void configureSimulatedServers(DynamicPropertyRegistry registry) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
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
                        || !body.contains("event-api")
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
        server.createContext("/api/v1/internal/events/", exchange -> {
            try (exchange) {
                if (!List.of("Bearer " + TEST_ACCESS_TOKEN).equals(
                        exchange.getRequestHeaders().get("Authorization"))) {
                    sendJson(exchange, 401, "{\"code\":\"UNAUTHORIZED\"}");
                    return;
                }
                String path = exchange.getRequestURI().getPath();
                String prefix = "/api/v1/internal/events/";
                String suffix = "/notification-snapshot";
                UUID eventId = UUID.fromString(path.substring(
                        prefix.length(), path.indexOf(suffix)));
                if (EVENT_ID.equals(eventId) || DRAFT_EVENT_ID.equals(eventId)
                        || CLOSED_EVENT_ID.equals(eventId) || CANCELLED_EVENT_ID.equals(eventId) || CANCELLATION_PENDING_EVENT_ID.equals(eventId)) {
                    String status = DRAFT_EVENT_ID.equals(eventId) ? "DRAFT"
                            : CLOSED_EVENT_ID.equals(eventId) ? "CLOSED"
                            : CANCELLATION_PENDING_EVENT_ID.equals(eventId) ? "CANCELLATION_PENDING"
                            : CANCELLED_EVENT_ID.equals(eventId) ? "CANCELLED"
                            : "PUBLISHED";
                    sendJson(exchange, 200, snapshot(eventId, status,
                            "\"2027-02-10T18:00:00Z\"", "\"2027-02-10T20:00:00Z\""));
                } else if (MISMATCHED_EVENT_ID.equals(eventId)) {
                    sendJson(exchange, 200, snapshot(EVENT_ID, "PUBLISHED",
                            "\"2027-02-10T18:00:00Z\"", "\"2027-02-10T20:00:00Z\""));
                } else if (INCOMPLETE_EVENT_ID.equals(eventId)) {
                    sendJson(exchange, 200, """
                            {"eventId":"%s","status":"PUBLISHED","startDate":"2027-02-10T18:00:00Z","venueId":12,"venueName":"Salle A"}
                            """.formatted(eventId));
                } else if (UNKNOWN_STATUS_EVENT_ID.equals(eventId)) {
                    sendJson(exchange, 200, snapshot(eventId, "SOMEWHERE",
                            "\"2027-02-10T18:00:00Z\"", "\"2027-02-10T20:00:00Z\""));
                } else if (INCOHERENT_DATES_EVENT_ID.equals(eventId)) {
                    sendJson(exchange, 200, snapshot(eventId, "PUBLISHED",
                            "\"2027-02-10T20:00:00Z\"", "\"2027-02-10T18:00:00Z\""));
                } else if (UNAUTHORIZED_EVENT_ID.equals(eventId)) {
                    sendJson(exchange, 401, "{\"code\":\"UNAUTHORIZED\"}");
                } else if (FORBIDDEN_EVENT_ID.equals(eventId)) {
                    sendJson(exchange, 403, "{\"code\":\"FORBIDDEN\"}");
                } else if (UNAVAILABLE_EVENT_ID.equals(eventId)) {
                    sendJson(exchange, 503, "{\"code\":\"UNAVAILABLE\"}");
                } else if (SLOW_EVENT_ID.equals(eventId)) {
                    try {
                        Thread.sleep(1500);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                    sendJson(exchange, 200, snapshot(eventId, "PUBLISHED",
                            "\"2027-02-10T18:00:00Z\"", "\"2027-02-10T20:00:00Z\""));
                } else {
                    sendJson(exchange, 404, "{\"code\":\"EVENT_NOT_FOUND\"}");
                }
            }
        });
        server.start();
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        registry.add("notification.event.base-url", () -> baseUrl);
        registry.add("spring.cloud.openfeign.client.config.notificationEventClient.connectTimeout",
                () -> "200");
        registry.add("spring.cloud.openfeign.client.config.notificationEventClient.readTimeout",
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
    void mapsTheValidatedFieldsDatesAndVenueOverHttp() {
        var snapshot = lookup.findSnapshot(EVENT_ID).orElseThrow();
        assertThat(snapshot.eventId()).isEqualTo(EVENT_ID);
        assertThat(snapshot.status()).isEqualTo("PUBLISHED");
        assertThat(snapshot.startDate()).isEqualTo(java.time.Instant.parse("2027-02-10T18:00:00Z"));
        assertThat(snapshot.endDate()).isEqualTo(java.time.Instant.parse("2027-02-10T20:00:00Z"));
        assertThat(snapshot.venueId()).isEqualTo(12L);
        assertThat(snapshot.venueName()).isEqualTo("Salle A");
    }

    @Test
    void mapsEachValidatedStatusOverHttp() {
        assertThat(lookup.findSnapshot(DRAFT_EVENT_ID).orElseThrow().status()).isEqualTo("DRAFT");
        assertThat(lookup.findSnapshot(CANCELLATION_PENDING_EVENT_ID).orElseThrow().status()).isEqualTo("CANCELLATION_PENDING");
        assertThat(lookup.findSnapshot(CLOSED_EVENT_ID).orElseThrow().status()).isEqualTo("CLOSED");
        assertThat(lookup.findSnapshot(CANCELLED_EVENT_ID).orElseThrow().status())
                .isEqualTo("CANCELLED");
    }

    @Test
    void returnsAnEmptySnapshotForAnUnknownEvent() {
        assertThat(lookup.findSnapshot(UUID.randomUUID())).isEmpty();
    }

    @Test
    void rejectsASnapshotThatDoesNotEchoTheRequestedEvent() {
        assertThatThrownBy(() -> lookup.findSnapshot(MISMATCHED_EVENT_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("does not match");
    }

    @Test
    void rejectsAnIncompleteSnapshotOverHttp() {
        assertThatThrownBy(() -> lookup.findSnapshot(INCOMPLETE_EVENT_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("incomplete");
    }

    @Test
    void rejectsAnUnknownStatusOverHttp() {
        assertThatThrownBy(() -> lookup.findSnapshot(UNKNOWN_STATUS_EVENT_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unexpected event status");
    }

    @Test
    void rejectsIncoherentDatesOverHttp() {
        assertThatThrownBy(() -> lookup.findSnapshot(INCOHERENT_DATES_EVENT_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("inconsistent event dates");
    }

    @Test
    void wrapsHttpFailuresAndTimeoutsAsRetryableErrors() {
        for (UUID eventId : List.of(
                UNAUTHORIZED_EVENT_ID, FORBIDDEN_EVENT_ID, UNAVAILABLE_EVENT_ID, SLOW_EVENT_ID)) {
            assertThatThrownBy(() -> lookup.findSnapshot(eventId))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Event notification snapshot lookup failed");
        }
    }

    @Test
    void obtainsTheTokenOnceAndSendsItOnEveryEventCall() {
        int tokensBefore = TOKEN_REQUESTS.get();
        assertThat(eventClient.findNotificationSnapshot(EVENT_ID).status()).isEqualTo("PUBLISHED");
        assertThat(eventClient.findNotificationSnapshot(DRAFT_EVENT_ID).status()).isEqualTo("DRAFT");
        int tokensAfterFirstCalls = TOKEN_REQUESTS.get();
        // Either a fresh token was required, or the previously cached one is reused.
        assertThat(tokensAfterFirstCalls).isIn(tokensBefore, tokensBefore + 1);
        assertThat(eventClient.findNotificationSnapshot(EVENT_ID).status()).isEqualTo("PUBLISHED");
        assertThat(TOKEN_REQUESTS.get()).isEqualTo(tokensAfterFirstCalls);
    }

    private static String snapshot(UUID eventId, String status, String startDate, String endDate) {
        return """
                {"eventId":"%s","status":"%s","startDate":%s,"endDate":%s,"venueId":12,"venueName":"Salle A"}
                """.formatted(eventId, status, startDate, endDate);
    }

    private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
    }
}
