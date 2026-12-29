package com.ticketflow.mcptoolserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.modelcontextprotocol.client.McpSyncClient;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Live checks against local services and a real Keycloak decoder.
 * The test is skipped unless MCP_LIVE_CUSTOMER_TOKEN is present.
 * Booking and Payment reads stay disabled in the default test configuration.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.config.location=classpath:/application-test.yaml",
                "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://localhost:8180/realms/ticketflow",
                "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost:8180/realms/ticketflow/protocol/openid-connect/certs"
        })
@Timeout(60)
class LivePlatformIntegrationTest {

    private static final String CUSTOMER_TOKEN = System.getenv("MCP_LIVE_CUSTOMER_TOKEN");
    private static final String TECHNICAL_TOKEN = System.getenv("MCP_LIVE_TECHNICAL_TOKEN");
    private static final String OTHER_CUSTOMER_TOKEN = System.getenv("MCP_LIVE_OTHER_CUSTOMER_TOKEN");
    private static final String WRONG_AUDIENCE_TOKEN = System.getenv("MCP_LIVE_WRONG_AUDIENCE_TOKEN");

    @LocalServerPort
    private int port;

    @BeforeEach
    void requireLiveTokensAndKeycloak() {
        assumeTrue(CUSTOMER_TOKEN != null && !CUSTOMER_TOKEN.isBlank(), "MCP_LIVE_CUSTOMER_TOKEN is not set");
        assumeTrue(keycloakIsUp(), "Keycloak is not reachable");
    }

    @DynamicPropertySource
    static void liveUrls(DynamicPropertyRegistry registry) {
        registry.add("ticketflow.services.event.base-url", () -> "http://127.0.0.1:8082");
        registry.add("ticketflow.services.customer.base-url", () -> "http://127.0.0.1:8081");
        registry.add("ticketflow.services.ticket.base-url", () -> "http://127.0.0.1:8084");
        registry.add("ticketflow.services.booking.base-url", () -> "http://127.0.0.1:8083");
        registry.add("ticketflow.services.payment.base-url", () -> "http://127.0.0.1:8086");
    }

    @Test
    void customerTokenCanCallPublicAndEnabledPersonalTools() {
        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + CUSTOMER_TOKEN)) {
            if (serviceUp("http://127.0.0.1:8082/actuator/health")) {
                var search = client.callTool(McpTestClient.call("search_events", Map.of("size", 1)));
                assertThat(search.isError()).isFalse();
                assertThat(McpTestClient.body(search)).containsEntry("status", "OK");
            }
            if (serviceUp("http://127.0.0.1:8081/actuator/health")) {
                var profile = client.callTool(McpTestClient.call("get_customer_profile", Map.of()));
                assertThat(profile.isError()).isFalse();
                assertThat(McpTestClient.body(profile)).containsEntry("status", "OK");
            }
            if (serviceUp("http://127.0.0.1:8084/actuator/health")) {
                var tickets = client.callTool(McpTestClient.call("get_my_tickets", Map.of("size", 1)));
                assertThat(tickets.isError()).isFalse();
                assertThat(McpTestClient.body(tickets)).containsEntry("status", "OK");
            }
        }
    }

    @Test
    void bookingAndPaymentReadsStayDisabledEvenWhenServicesAreUp() {
        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + CUSTOMER_TOKEN)) {
            var bookings = client.callTool(McpTestClient.call("list_my_bookings", Map.of()));
            var payment = client.callTool(McpTestClient.call(
                    "get_payment_status",
                    Map.of("paymentId", "c4f2a0b1-2d3e-4f50-9a1b-2c3d4e5f6a7b")));

            assertThat(bookings.isError()).isTrue();
            assertThat(McpTestClient.body(bookings)).containsEntry("code", "CONTRACT_NOT_CONFIRMED");
            assertThat(payment.isError()).isTrue();
            assertThat(McpTestClient.body(payment)).containsEntry("code", "CONTRACT_NOT_CONFIRMED");
        }
    }

    @Test
    void mcpRejectsMissingInvalidAndWrongAudienceTokens() throws Exception {
        String initialize = """
                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"live-auth","version":"0.0.1"}}}
                """;
        HttpClient client = HttpClient.newHttpClient();
        HttpResponse<String> missing = client.send(mcpRequest(initialize, null), HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> invalid = client.send(mcpRequest(initialize, "Bearer not-a-token"), HttpResponse.BodyHandlers.ofString());
        assertThat(missing.statusCode()).isEqualTo(401);
        assertThat(invalid.statusCode()).isEqualTo(401);
        assumeTrue(WRONG_AUDIENCE_TOKEN != null && !WRONG_AUDIENCE_TOKEN.isBlank(),
                "MCP_LIVE_WRONG_AUDIENCE_TOKEN is not set");
        HttpResponse<String> wrongAudience = client.send(
                mcpRequest(initialize, "Bearer " + WRONG_AUDIENCE_TOKEN), HttpResponse.BodyHandlers.ofString());
        assertThat(wrongAudience.statusCode()).isEqualTo(401);
    }

    @Test
    void technicalIdentityCanSearchEventsAndCannotReadPrivateTools() {
        assumeTrue(TECHNICAL_TOKEN != null && !TECHNICAL_TOKEN.isBlank(), "MCP_LIVE_TECHNICAL_TOKEN is not set");
        try (McpSyncClient technical = McpTestClient.connect(port, "Bearer " + TECHNICAL_TOKEN)) {
            if (serviceUp("http://127.0.0.1:8082/actuator/health")) {
                var search = technical.callTool(McpTestClient.call("search_events", Map.of("size", 1)));
                assertThat(search.isError()).isFalse();
            }
            var profile = technical.callTool(McpTestClient.call("get_customer_profile", Map.of()));
            var tickets = technical.callTool(McpTestClient.call("get_my_tickets", Map.of()));
            var bookings = technical.callTool(McpTestClient.call("list_my_bookings", Map.of()));
            var payment = technical.callTool(McpTestClient.call(
                    "get_payment_status",
                    Map.of("paymentId", "c4f2a0b1-2d3e-4f50-9a1b-2c3d4e5f6a7b")));

            assertThat(McpTestClient.body(profile)).containsEntry("code", "AUTHENTICATION_FAILED");
            assertThat(McpTestClient.body(tickets)).containsEntry("code", "AUTHENTICATION_FAILED");
            assertThat(McpTestClient.body(bookings)).containsEntry("code", "AUTHENTICATION_FAILED");
            assertThat(McpTestClient.body(payment)).containsEntry("code", "AUTHENTICATION_FAILED");
        }
    }

    @Test
    void bookingServiceHidesAnotherCustomersBooking() throws Exception {
        assumeTrue(OTHER_CUSTOMER_TOKEN != null && !OTHER_CUSTOMER_TOKEN.isBlank(),
                "MCP_LIVE_OTHER_CUSTOMER_TOKEN is not set");
        assumeTrue(serviceUp("http://127.0.0.1:8083/actuator/health"), "Booking Service is not running");

        HttpClient http = HttpClient.newHttpClient();
        HttpResponse<String> mine = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:8083/api/v1/me/bookings?size=1"))
                        .header("Authorization", "Bearer " + CUSTOMER_TOKEN)
                        .timeout(Duration.ofSeconds(5))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assumeTrue(mine.statusCode() == 200, "Customer token cannot list bookings");
        String bookingId = firstBookingId(mine.body());
        assumeTrue(bookingId != null, "The live customer has no booking to probe");

        HttpResponse<String> foreign = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:8083/api/v1/bookings/" + bookingId))
                        .header("Authorization", "Bearer " + OTHER_CUSTOMER_TOKEN)
                        .timeout(Duration.ofSeconds(5))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(foreign.statusCode()).isEqualTo(404);
    }

    private HttpRequest mcpRequest(String body, String authorization) {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/mcp"))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (authorization != null) {
            builder.header("Authorization", authorization);
        }
        return builder.build();
    }

    private static boolean keycloakIsUp() {
        return serviceUp("http://127.0.0.1:8180/realms/ticketflow");
    }

    private static boolean serviceUp(String url) {
        try {
            HttpResponse<String> response = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(2))
                    .build()
                    .send(
                            HttpRequest.newBuilder(URI.create(url))
                                    .timeout(Duration.ofSeconds(3))
                                    .GET()
                                    .build(),
                            HttpResponse.BodyHandlers.ofString());
            return response.statusCode() == 200;
        } catch (Exception ex) {
            return false;
        }
    }

    private static String firstBookingId(String body) {
        int marker = body.indexOf("\"id\":\"");
        if (marker < 0) {
            return null;
        }
        int start = marker + 6;
        int end = body.indexOf('"', start);
        return end > start ? body.substring(start, end) : null;
    }
}
