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
import java.util.List;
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
    void technicalIdentityCanUsePublicEventToolsAndCannotReachPrivateTools() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v1/events"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"content\":[{\"id\":\"e4f5a6b7-c8d9-4e0f-a1b2-c3d4e5f6a7b8\",\"title\":\"Jazz Night\"}]}")));
        WIREMOCK.stubFor(get(urlEqualTo("/api/v1/events/e4f5a6b7-c8d9-4e0f-a1b2-c3d4e5f6a7b8"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"e4f5a6b7-c8d9-4e0f-a1b2-c3d4e5f6a7b8\",\"title\":\"Jazz Night\"}")));

        try (McpSyncClient technical = McpTestClient.connect(
                port, "Bearer " + TestJwtDecoderConfiguration.TECHNICAL_TOKEN)) {
            var search = technical.callTool(McpTestClient.call("search_events", Map.of("q", "jazz")));
            var details = technical.callTool(McpTestClient.call(
                    "get_event_details", Map.of("eventId", "e4f5a6b7-c8d9-4e0f-a1b2-c3d4e5f6a7b8")));
            var profile = technical.callTool(McpTestClient.call("get_customer_profile", Map.of()));
            var preferences = technical.callTool(McpTestClient.call("get_customer_preferences", Map.of()));
            var tickets = technical.callTool(McpTestClient.call("get_my_tickets", Map.of()));
            var ticket = technical.callTool(McpTestClient.call(
                    "get_my_ticket", Map.of("ticketId", "7d09ea60-5ba3-4a39-a13b-d5b15055f39c")));
            var bookings = technical.callTool(McpTestClient.call("list_my_bookings", Map.of()));
            var booking = technical.callTool(McpTestClient.call(
                    "get_booking_status", Map.of("bookingId", "b3e1f9a0-1c2d-4e5f-8a9b-0c1d2e3f4a5b")));
            var payment = technical.callTool(McpTestClient.call(
                    "get_payment_status", Map.of("paymentId", "c4f2a0b1-2d3e-4f50-9a1b-2c3d4e5f6a7b")));
            var payments = technical.callTool(McpTestClient.call(
                    "get_payments_by_booking", Map.of("bookingId", "b3e1f9a0-1c2d-4e5f-8a9b-0c1d2e3f4a5b")));

            assertThat(search.isError()).isFalse();
            assertThat(McpTestClient.body(search)).containsEntry("status", "OK");
            assertThat(details.isError()).isFalse();
            assertThat(McpTestClient.body(details)).containsEntry("status", "OK");
            assertThat(profile.isError()).isTrue();
            assertThat(McpTestClient.body(profile)).containsEntry("code", "AUTHENTICATION_FAILED");
            assertThat(preferences.isError()).isTrue();
            assertThat(McpTestClient.body(preferences)).containsEntry("code", "AUTHENTICATION_FAILED");
            assertThat(tickets.isError()).isTrue();
            assertThat(McpTestClient.body(tickets)).containsEntry("code", "AUTHENTICATION_FAILED");
            assertThat(ticket.isError()).isTrue();
            assertThat(McpTestClient.body(ticket)).containsEntry("code", "AUTHENTICATION_FAILED");
            assertThat(bookings.isError()).isTrue();
            assertThat(McpTestClient.body(bookings)).containsEntry("code", "AUTHENTICATION_FAILED");
            assertThat(booking.isError()).isTrue();
            assertThat(McpTestClient.body(booking)).containsEntry("code", "AUTHENTICATION_FAILED");
            assertThat(payment.isError()).isTrue();
            assertThat(McpTestClient.body(payment)).containsEntry("code", "AUTHENTICATION_FAILED");
            assertThat(payments.isError()).isTrue();
            assertThat(McpTestClient.body(payments)).containsEntry("code", "AUTHENTICATION_FAILED");
        }
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/api/v1/events"))
                .withHeader("Authorization", absent()));
        WIREMOCK.verify(getRequestedFor(urlEqualTo("/api/v1/events/e4f5a6b7-c8d9-4e0f-a1b2-c3d4e5f6a7b8"))
                .withHeader("Authorization", absent()));
        WIREMOCK.verify(0, getRequestedFor(urlEqualTo("/api/customers/me")));
        WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo("/api/v1/me/tickets")));
        WIREMOCK.verify(0, getRequestedFor(urlEqualTo("/api/v1/me/bookings")));
        WIREMOCK.verify(0, getRequestedFor(urlEqualTo("/api/v1/bookings/b3e1f9a0-1c2d-4e5f-8a9b-0c1d2e3f4a5b")));
        WIREMOCK.verify(0, getRequestedFor(urlEqualTo("/api/payments/c4f2a0b1-2d3e-4f50-9a1b-2c3d4e5f6a7b")));
    }

    @Test
    void searchEventsForwardsPublishedPriceFilters() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v1/events"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"content\":[]}")));

        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var result = client.callTool(McpTestClient.call(
                    "search_events", Map.of("minPrice", 100, "maxPrice", 200, "size", 1)));

            assertThat(result.isError()).isFalse();
            assertThat(McpTestClient.body(result)).containsEntry("status", "OK");
        }
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/api/v1/events"))
                .withQueryParam("minPrice", equalTo("100.0"))
                .withQueryParam("maxPrice", equalTo("200.0"))
                .withHeader("Authorization", absent()));
    }

    @Test
    void searchEventsRejectsAnInvertedPriceRangeBeforeCallingEventService() {
        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var result = client.callTool(McpTestClient.call(
                    "search_events", Map.of("minPrice", 90, "maxPrice", 80)));

            assertThat(result.isError()).isTrue();
            assertThat(McpTestClient.body(result)).containsEntry("code", "INVALID_ARGUMENTS");
        }
        WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo("/api/v1/events")));
    }

    @Test
    void getEventDetailsReportsADownstreamNotFound() {
        WIREMOCK.stubFor(get(urlEqualTo("/api/v1/events/00000000-0000-4000-8000-000000000000"))
                .willReturn(aResponse()
                        .withStatus(404)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"code\":\"NOT_FOUND\",\"message\":\"Événement publié introuvable.\"}")));

        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var result = client.callTool(McpTestClient.call(
                    "get_event_details", Map.of("eventId", "00000000-0000-4000-8000-000000000000")));

            assertThat(result.isError()).isTrue();
            assertThat(McpTestClient.body(result)).containsEntry("code", "DOWNSTREAM_HTTP_ERROR");
        }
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
                    "lines", List.of(Map.of("ticketTierId", "f1e2d3c4-b5a6-4978-8695-a4b3c2d1e0f9", "quantity", 2)),
                    "idempotencyKey", "idem-1")));

            assertThat(result.isError()).isTrue();
            assertThat(McpTestClient.body(result)).containsEntry("code", "CONFIRMATION_UNAVAILABLE");
        }
        WIREMOCK.verify(0, postRequestedFor(urlEqualTo("/api/v1/bookings")));
    }

    @Test
    void createBookingRejectsDuplicateTiersAndOversizedOrders() {
        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var duplicate = client.callTool(McpTestClient.call("create_booking", Map.of(
                    "eventId", "e4f5a6b7-c8d9-4e0f-a1b2-c3d4e5f6a7b8",
                    "lines", List.of(
                            Map.of("ticketTierId", "f1e2d3c4-b5a6-4978-8695-a4b3c2d1e0f9", "quantity", 1),
                            Map.of("ticketTierId", "f1e2d3c4-b5a6-4978-8695-a4b3c2d1e0f9", "quantity", 1)),
                    "idempotencyKey", "idem-dup")));
            var oversized = client.callTool(McpTestClient.call("create_booking", Map.of(
                    "eventId", "e4f5a6b7-c8d9-4e0f-a1b2-c3d4e5f6a7b8",
                    "lines", List.of(
                            Map.of("ticketTierId", "f1e2d3c4-b5a6-4978-8695-a4b3c2d1e0f9", "quantity", 6),
                            Map.of("ticketTierId", "a1b2c3d4-e5f6-4789-8abc-def012345678", "quantity", 5)),
                    "idempotencyKey", "idem-limit")));

            assertThat(duplicate.isError()).isTrue();
            assertThat(McpTestClient.body(duplicate)).containsEntry("code", "INVALID_ARGUMENTS");
            assertThat(oversized.isError()).isTrue();
            assertThat(McpTestClient.body(oversized)).containsEntry("code", "INVALID_ARGUMENTS");
        }
        WIREMOCK.verify(0, postRequestedFor(urlEqualTo("/api/v1/bookings")));
    }

    @Test
    void cancelBookingStaysDisabled() {
        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var result = client.callTool(McpTestClient.call("cancel_booking", Map.of(
                    "bookingId", "b3e1f9a0-1c2d-4e5f-8a9b-0c1d2e3f4a5b",
                    "reason", "changed plans")));

            assertThat(result.isError()).isTrue();
            assertThat(McpTestClient.body(result)).containsEntry("code", "CONFIRMATION_UNAVAILABLE");
        }
        WIREMOCK.verify(0, postRequestedFor(urlEqualTo("/api/v1/bookings/b3e1f9a0-1c2d-4e5f-8a9b-0c1d2e3f4a5b/cancel")));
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
    void initiatePaymentRejectsAProviderThatThePaymentDtoWouldReject() {
        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var result = client.callTool(McpTestClient.call("initiate_payment", Map.of(
                    "bookingId", "b3e1f9a0-1c2d-4e5f-8a9b-0c1d2e3f4a5b",
                    "provider", "card 4242",
                    "idempotencyKey", "pay-once")));

            assertThat(result.isError()).isTrue();
            assertThat(McpTestClient.text(result)).contains("provider");
        }
        WIREMOCK.verify(0, postRequestedFor(urlEqualTo("/api/payments")));
    }

    @Test
    void paymentReadsRequireThePaymentAudienceAndStayDisabled() {
        try (McpSyncClient customer = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN);
                McpSyncClient mcpOnly = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.MCP_ONLY_TOKEN)) {
            var status = customer.callTool(McpTestClient.call(
                    "get_payment_status", Map.of("paymentId", "c4f2a0b1-2d3e-4f50-9a1b-2c3d4e5f6a7b")));
            var byBooking = customer.callTool(McpTestClient.call(
                    "get_payments_by_booking", Map.of("bookingId", "b3e1f9a0-1c2d-4e5f-8a9b-0c1d2e3f4a5b")));
            var refused = mcpOnly.callTool(McpTestClient.call(
                    "get_payment_status", Map.of("paymentId", "c4f2a0b1-2d3e-4f50-9a1b-2c3d4e5f6a7b")));
            var bookingAudience = mcpOnly.callTool(McpTestClient.call("list_my_bookings", Map.of()));

            assertThat(status.isError()).isTrue();
            assertThat(McpTestClient.body(status)).containsEntry("code", "CONTRACT_NOT_CONFIRMED");
            assertThat(byBooking.isError()).isTrue();
            assertThat(McpTestClient.body(byBooking)).containsEntry("code", "CONTRACT_NOT_CONFIRMED");
            assertThat(refused.isError()).isTrue();
            assertThat(McpTestClient.body(refused)).containsEntry("code", "AUTHENTICATION_FAILED");
            assertThat(bookingAudience.isError()).isTrue();
            assertThat(McpTestClient.body(bookingAudience)).containsEntry("code", "AUTHENTICATION_FAILED");
        }
        WIREMOCK.verify(0, getRequestedFor(urlEqualTo("/api/payments/c4f2a0b1-2d3e-4f50-9a1b-2c3d4e5f6a7b")));
        WIREMOCK.verify(0, getRequestedFor(urlEqualTo("/api/payments/booking/b3e1f9a0-1c2d-4e5f-8a9b-0c1d2e3f4a5b")));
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

    @Test
    void getMyTicketsForwardsTheCallerTokenAndAcceptsUsed() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v1/me/tickets"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"items":[{"ticketId":"7d09ea60-5ba3-4a39-a13b-d5b15055f39c","status":"USED"}],"page":0,"size":20,"totalElements":1,"totalPages":1}
                                """)));

        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var result = client.callTool(McpTestClient.call("get_my_tickets", Map.of("status", "USED")));

            assertThat(result.isError()).isFalse();
            assertThat(McpTestClient.body(result)).containsEntry("status", "OK");
        }
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/api/v1/me/tickets"))
                .withQueryParam("status", equalTo("USED"))
                .withHeader("Authorization", equalTo("Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)));
    }

    @Test
    void ticketToolsRefuseMissingAudienceRoleAndDownstreamUnauthorized() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v1/me/tickets"))
                .willReturn(aResponse().withStatus(401).withBody("{\"detail\":\"Jeton absent ou invalide\"}")));

        try (McpSyncClient mcpOnly = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.MCP_ONLY_TOKEN);
                McpSyncClient noRole = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.NO_ROLE_TOKEN);
                McpSyncClient customer = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var missingAudience = mcpOnly.callTool(McpTestClient.call("get_my_tickets", Map.of()));
            var missingRole = noRole.callTool(McpTestClient.call("get_my_tickets", Map.of()));
            var downstreamUnauthorized = customer.callTool(McpTestClient.call("get_my_tickets", Map.of()));

            assertThat(missingAudience.isError()).isTrue();
            assertThat(McpTestClient.body(missingAudience)).containsEntry("code", "AUTHENTICATION_FAILED");
            assertThat(missingRole.isError()).isTrue();
            assertThat(McpTestClient.body(missingRole)).containsEntry("code", "AUTHENTICATION_FAILED");
            assertThat(downstreamUnauthorized.isError()).isTrue();
            assertThat(McpTestClient.body(downstreamUnauthorized)).containsEntry("code", "AUTHENTICATION_FAILED");
        }
    }

    @Test
    void getMyTicketsRejectsAnUnknownStatus() {
        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var result = client.callTool(McpTestClient.call("get_my_tickets", Map.of("status", "PENDING")));

            assertThat(result.isError()).isTrue();
            assertThat(McpTestClient.body(result)).containsEntry("code", "INVALID_ARGUMENTS");
        }
        WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo("/api/v1/me/tickets")));
    }
}
