package com.ticketflow.mcptoolserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.modelcontextprotocol.client.McpSyncClient;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "spring.config.location=classpath:/application-test.yaml")
@Import(TestJwtDecoderConfiguration.class)
@Timeout(40)
class LiveEventCatalogIntegrationTest {

    private static final String EVENT_BASE_URL = "http://127.0.0.1:8082";
    private static final String JAZZ_NIGHT_ID = "e4f5a6b7-c8d9-4e0f-a1b2-c3d4e5f6a7b8";

    @LocalServerPort
    private int port;

    @BeforeAll
    static void requireLiveEventService() {
        assumeTrue(eventServiceIsUp(), "Event Service is not running on " + EVENT_BASE_URL);
    }

    @DynamicPropertySource
    static void eventServiceUrl(DynamicPropertyRegistry registry) {
        registry.add("ticketflow.services.event.base-url", () -> EVENT_BASE_URL);
    }

    @Test
    void searchEventsCallsTheLiveCatalog() {
        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var result = client.callTool(McpTestClient.call(
                    "search_events", Map.of("q", "jazz", "minPrice", 100, "maxPrice", 200, "size", 1)));

            assertThat(result.isError()).isFalse();
            Map<String, Object> body = McpTestClient.body(result);
            assertThat(body).containsEntry("status", "OK");
            @SuppressWarnings("unchecked")
            Map<String, Object> data = (Map<String, Object>) body.get("data");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> content = (List<Map<String, Object>>) data.get("content");
            assertThat(content).isNotEmpty();
            assertThat(content.get(0)).containsEntry("title", "Jazz Night");
        }
    }

    @Test
    void getEventDetailsCallsTheLiveCatalogAndExposesAvailableCapacity() {
        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var result = client.callTool(McpTestClient.call("get_event_details", Map.of("eventId", JAZZ_NIGHT_ID)));

            assertThat(result.isError()).isFalse();
            Map<String, Object> body = McpTestClient.body(result);
            assertThat(body).containsEntry("status", "OK");
            @SuppressWarnings("unchecked")
            Map<String, Object> data = (Map<String, Object>) body.get("data");
            assertThat(data).containsEntry("id", JAZZ_NIGHT_ID).containsEntry("title", "Jazz Night");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> tiers = (List<Map<String, Object>>) data.get("tiers");
            assertThat(tiers).isNotEmpty();
            assertThat(tiers.get(0)).containsKey("availableCapacity");
        }
    }

    @Test
    void liveCatalogReportsUnknownEventsAndRejectsInvalidToolArguments() {
        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var missing = client.callTool(McpTestClient.call(
                    "get_event_details", Map.of("eventId", "00000000-0000-4000-8000-000000000000")));
            var invalidId = client.callTool(McpTestClient.call("get_event_details", Map.of("eventId", "not-a-uuid")));
            var invertedPrice = client.callTool(McpTestClient.call(
                    "search_events", Map.of("minPrice", 90, "maxPrice", 80)));

            assertThat(missing.isError()).isTrue();
            assertThat(McpTestClient.body(missing)).containsEntry("code", "DOWNSTREAM_HTTP_ERROR");
            assertThat(invalidId.isError()).isTrue();
            assertThat(McpTestClient.text(invalidId)).contains("eventId");
            assertThat(invertedPrice.isError()).isTrue();
            assertThat(McpTestClient.body(invertedPrice)).containsEntry("code", "INVALID_ARGUMENTS");
        }
    }

    private static boolean eventServiceIsUp() {
        try {
            HttpResponse<String> health = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(2))
                    .build()
                    .send(
                            HttpRequest.newBuilder(URI.create(EVENT_BASE_URL + "/actuator/health"))
                                    .timeout(Duration.ofSeconds(2))
                                    .GET()
                                    .build(),
                            HttpResponse.BodyHandlers.ofString());
            return health.statusCode() == 200 && health.body().contains("\"status\":\"UP\"");
        } catch (Exception ex) {
            return false;
        }
    }
}
