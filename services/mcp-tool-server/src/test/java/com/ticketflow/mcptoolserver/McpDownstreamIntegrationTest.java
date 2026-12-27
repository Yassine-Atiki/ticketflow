package com.ticketflow.mcptoolserver;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.modelcontextprotocol.client.McpSyncClient;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "spring.config.location=classpath:/application-test.yaml")
@Import(TestJwtDecoderConfiguration.class)
@TestPropertySource(properties = {
        "ticketflow.services.booking.operations.create.contract-confirmed=true",
        "ticketflow.services.payment.operations.initiate.contract-confirmed=true"
})
@Timeout(40)
class McpDownstreamIntegrationTest {

    private static final WireMockServer WIREMOCK = new WireMockServer(wireMockConfig().dynamicPort());

    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void downstreamUrls(DynamicPropertyRegistry registry) {
        if (!WIREMOCK.isRunning()) {
            WIREMOCK.start();
        }
        String baseUrl = WIREMOCK.baseUrl();
        registry.add("ticketflow.services.event.base-url", () -> baseUrl);
        registry.add("ticketflow.services.booking.base-url", () -> baseUrl);
        registry.add("ticketflow.services.payment.base-url", () -> baseUrl);
        registry.add("ticketflow.services.customer.base-url", () -> baseUrl);
        registry.add("ticketflow.services.ticket.base-url", () -> baseUrl);
    }

    @AfterAll
    static void stopWireMock() {
        if (WIREMOCK.isRunning()) {
            WIREMOCK.stop();
        }
    }

    @BeforeEach
    void reset() {
        WIREMOCK.resetAll();
    }

    @Test
    void searchEventsCallsThePublicCatalogWithoutForwardingTheToken() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v1/events"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"content\":[{\"id\":\"e4f5a6b7-c8d9-4e0f-a1b2-c3d4e5f6a7b8\",\"title\":\"Jazz Night\"}]}")));

        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var result = client.callTool(McpTestClient.call("search_events", Map.of("q", "jazz")));

            assertThat(result.isError()).isFalse();
            assertThat(McpTestClient.body(result)).containsEntry("status", "OK");
        }
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/api/v1/events"))
                .withQueryParam("q", equalTo("jazz"))
                .withHeader("Authorization", absent()));
    }

    @Test
    void getEventDetailsCallsThePublicCatalog() {
        WIREMOCK.stubFor(get(urlEqualTo("/api/v1/events/e4f5a6b7-c8d9-4e0f-a1b2-c3d4e5f6a7b8"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"e4f5a6b7-c8d9-4e0f-a1b2-c3d4e5f6a7b8\",\"title\":\"Jazz Night\"}")));

        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var result = client.callTool(McpTestClient.call(
                    "get_event_details", Map.of("eventId", "e4f5a6b7-c8d9-4e0f-a1b2-c3d4e5f6a7b8")));

            assertThat(result.isError()).isFalse();
            assertThat(McpTestClient.body(result)).containsEntry("status", "OK");
        }
        WIREMOCK.verify(getRequestedFor(urlEqualTo("/api/v1/events/e4f5a6b7-c8d9-4e0f-a1b2-c3d4e5f6a7b8"))
                .withHeader("Authorization", absent()));
    }

    @Test
    void getCustomerProfileUsesTheAuthenticatedMePath() {
        WIREMOCK.stubFor(get(urlEqualTo("/api/customers/me"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"id":42,"firstName":"Sara","lastName":"Idrissi","email":"sara@example.com","phone":"+212600000000","createdAt":"2026-01-01T00:00:00Z"}
                                """)));

        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var result = client.callTool(McpTestClient.call("get_customer_profile", Map.of()));

            assertThat(result.isError()).isFalse();
            assertThat(McpTestClient.body(result)).containsEntry("status", "OK");
        }
        WIREMOCK.verify(getRequestedFor(urlEqualTo("/api/customers/me"))
                .withHeader("Authorization", equalTo("Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)));
        WIREMOCK.verify(0, getRequestedFor(urlEqualTo("/api/customers/42")));
    }

    @Test
    void personalToolsRefuseATokenWithoutTheDownstreamAudience() {
        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.MCP_ONLY_TOKEN)) {
            var result = client.callTool(McpTestClient.call("get_customer_profile", Map.of()));

            assertThat(result.isError()).isTrue();
            assertThat(McpTestClient.body(result)).containsEntry("code", "AUTHENTICATION_FAILED");
        }
        WIREMOCK.verify(0, getRequestedFor(urlEqualTo("/api/customers/me")));
    }

    @Test
    void createBookingStaysDisabledEvenWhenTheContractFlagIsTrue() {
        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var result = client.callTool(McpTestClient.call("create_booking", Map.of(
                    "eventId", "e4f5a6b7-c8d9-4e0f-a1b2-c3d4e5f6a7b8",
                    "lines", java.util.List.of(Map.of("ticketTierId", "f1e2d3c4-b5a6-4978-8695-a4b3c2d1e0f9", "quantity", 2)),
                    "idempotencyKey", "idem-1")));

            assertThat(result.isError()).isTrue();
            assertThat(McpTestClient.body(result)).containsEntry("code", "CONFIRMATION_UNAVAILABLE");
        }
        WIREMOCK.verify(0, postRequestedFor(urlEqualTo("/api/v1/bookings")));
    }

    @Test
    void bookingReadsStayDisabledUntilBookingControllersLand() {
        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var list = client.callTool(McpTestClient.call("list_my_bookings", Map.of()));
            var status = client.callTool(McpTestClient.call(
                    "get_booking_status", Map.of("bookingId", "b3e1f9a0-1c2d-4e5f-8a9b-0c1d2e3f4a5b")));

            assertThat(list.isError()).isTrue();
            assertThat(McpTestClient.body(list)).containsEntry("code", "CONTRACT_NOT_CONFIRMED");
            assertThat(status.isError()).isTrue();
            assertThat(McpTestClient.body(status)).containsEntry("code", "CONTRACT_NOT_CONFIRMED");
        }
        WIREMOCK.verify(0, getRequestedFor(urlEqualTo("/api/v1/me/bookings")));
        WIREMOCK.verify(0, getRequestedFor(urlEqualTo("/api/v1/bookings/b3e1f9a0-1c2d-4e5f-8a9b-0c1d2e3f4a5b")));
    }

    @Test
    void paymentWritesStayDisabledEvenWhenTheContractFlagIsTrue() {
        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var result = client.callTool(McpTestClient.call("initiate_payment", Map.of(
                    "bookingId", "b3e1f9a0-1c2d-4e5f-8a9b-0c1d2e3f4a5b",
                    "idempotencyKey", "pay-once")));

            assertThat(result.isError()).isTrue();
            assertThat(McpTestClient.body(result)).containsEntry("code", "CONFIRMATION_UNAVAILABLE");
        }
        WIREMOCK.verify(0, postRequestedFor(urlEqualTo("/api/payments")));
    }

    @Test
    void ticketControlCodeIsRedacted() {
        WIREMOCK.stubFor(get(urlEqualTo("/api/v1/me/tickets/7d09ea60-5ba3-4a39-a13b-d5b15055f39c"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"ticketId":"7d09ea60-5ba3-4a39-a13b-d5b15055f39c","status":"ISSUED","controlCode":"tkt_secret"}
                                """)));

        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var result = client.callTool(McpTestClient.call(
                    "get_my_ticket", Map.of("ticketId", "7d09ea60-5ba3-4a39-a13b-d5b15055f39c")));

            assertThat(result.isError()).isFalse();
            @SuppressWarnings("unchecked")
            Map<String, Object> data = (Map<String, Object>) McpTestClient.body(result).get("data");
            assertThat(data).containsEntry("controlCode", "[redacted]");
        }
    }
}
