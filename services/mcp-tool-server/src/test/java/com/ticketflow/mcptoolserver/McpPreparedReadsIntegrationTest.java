package com.ticketflow.mcptoolserver;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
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
        "ticketflow.services.booking.operations.mine.contract-confirmed=true",
        "ticketflow.services.booking.operations.status.contract-confirmed=true",
        "ticketflow.services.payment.operations.status.contract-confirmed=true",
        "ticketflow.services.payment.operations.byBooking.contract-confirmed=true"
})
@Timeout(40)
class McpPreparedReadsIntegrationTest {

    private static final WireMockServer WIREMOCK = new WireMockServer(wireMockConfig().dynamicPort());
    private static final String BOOKING_ID = "b3e1f9a0-1c2d-4e5f-8a9b-0c1d2e3f4a5b";
    private static final String PAYMENT_ID = "c4f2a0b1-2d3e-4f50-9a1b-2c3d4e5f6a7b";

    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void downstreamUrls(DynamicPropertyRegistry registry) {
        if (!WIREMOCK.isRunning()) {
            WIREMOCK.start();
        }
        String baseUrl = WIREMOCK.baseUrl();
        registry.add("ticketflow.services.booking.base-url", () -> baseUrl);
        registry.add("ticketflow.services.payment.base-url", () -> baseUrl);
        registry.add("ticketflow.services.event.base-url", () -> baseUrl);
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
    void bookingReadsForwardTheCustomerTokenAndDoNotAcceptACallerOwner() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v1/me/bookings"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"content":[{"id":"%s","status":"PENDING_PAYMENT"}],"page":0,"size":20,"totalElements":1,"totalPages":1}
                                """.formatted(BOOKING_ID))));
        WIREMOCK.stubFor(get(urlEqualTo("/api/v1/bookings/" + BOOKING_ID))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"" + BOOKING_ID + "\",\"status\":\"CONFIRMED\"}")));

        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var list = client.callTool(McpTestClient.call(
                    "list_my_bookings", Map.of("status", "PENDING_PAYMENT", "page", 0, "size", 20)));
            var status = client.callTool(McpTestClient.call("get_booking_status", Map.of("bookingId", BOOKING_ID)));

            assertThat(list.isError()).isFalse();
            assertThat(McpTestClient.body(list)).containsEntry("status", "OK");
            assertThat(status.isError()).isFalse();
            assertThat(McpTestClient.body(status)).containsEntry("status", "OK");
        }
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/api/v1/me/bookings"))
                .withQueryParam("status", equalTo("PENDING_PAYMENT"))
                .withQueryParam("page", equalTo("0"))
                .withQueryParam("size", equalTo("20"))
                .withHeader("Authorization", equalTo("Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)));
        WIREMOCK.verify(getRequestedFor(urlEqualTo("/api/v1/bookings/" + BOOKING_ID))
                .withHeader("Authorization", equalTo("Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)));
    }

    @Test
    void bookingReadsRefuseTechnicalIdentityMissingAudienceAndMissingRole() {
        try (McpSyncClient technical = McpTestClient.connect(
                        port, "Bearer " + TestJwtDecoderConfiguration.TECHNICAL_TOKEN);
                McpSyncClient mcpOnly = McpTestClient.connect(
                        port, "Bearer " + TestJwtDecoderConfiguration.MCP_ONLY_TOKEN);
                McpSyncClient admin = McpTestClient.connect(
                        port, "Bearer " + TestJwtDecoderConfiguration.ADMIN_TOKEN)) {
            var technicalList = technical.callTool(McpTestClient.call("list_my_bookings", Map.of()));
            var missingAudience = mcpOnly.callTool(McpTestClient.call(
                    "get_booking_status", Map.of("bookingId", BOOKING_ID)));
            var adminList = admin.callTool(McpTestClient.call("list_my_bookings", Map.of()));

            assertThat(McpTestClient.body(technicalList)).containsEntry("code", "AUTHENTICATION_FAILED");
            assertThat(McpTestClient.body(missingAudience)).containsEntry("code", "AUTHENTICATION_FAILED");
            assertThat(McpTestClient.body(adminList)).containsEntry("code", "AUTHENTICATION_FAILED");
        }
        WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo("/api/v1/me/bookings")));
        WIREMOCK.verify(0, getRequestedFor(urlEqualTo("/api/v1/bookings/" + BOOKING_ID)));
    }

    @Test
    void bookingReadsSurfaceDownstreamOwnershipFailures() {
        WIREMOCK.stubFor(get(urlEqualTo("/api/v1/bookings/" + BOOKING_ID))
                .willReturn(aResponse()
                        .withStatus(404)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"code\":\"BOOKING_NOT_FOUND\",\"message\":\"Réservation introuvable.\"}")));

        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var result = client.callTool(McpTestClient.call("get_booking_status", Map.of("bookingId", BOOKING_ID)));

            assertThat(result.isError()).isTrue();
            assertThat(McpTestClient.body(result)).containsEntry("code", "DOWNSTREAM_HTTP_ERROR");
            assertThat(McpTestClient.text(result)).contains("BOOKING_NOT_FOUND");
        }
    }

    @Test
    void paymentReadsForwardTheCustomerTokenAndAcceptAnArrayPayload() {
        WIREMOCK.stubFor(get(urlEqualTo("/api/payments/" + PAYMENT_ID))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"" + PAYMENT_ID + "\",\"bookingId\":\"" + BOOKING_ID + "\",\"status\":\"PENDING\"}")));
        WIREMOCK.stubFor(get(urlEqualTo("/api/payments/booking/" + BOOKING_ID))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("[{\"id\":\"" + PAYMENT_ID + "\",\"status\":\"PENDING\"}]")));

        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var status = client.callTool(McpTestClient.call("get_payment_status", Map.of("paymentId", PAYMENT_ID)));
            var byBooking = client.callTool(McpTestClient.call(
                    "get_payments_by_booking", Map.of("bookingId", BOOKING_ID)));

            assertThat(status.isError()).isFalse();
            assertThat(McpTestClient.body(status)).containsEntry("status", "OK");
            assertThat(byBooking.isError()).isFalse();
            assertThat(McpTestClient.body(byBooking).get("data")).isInstanceOf(List.class);
        }
        WIREMOCK.verify(getRequestedFor(urlEqualTo("/api/payments/" + PAYMENT_ID))
                .withHeader("Authorization", equalTo("Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)));
        WIREMOCK.verify(getRequestedFor(urlEqualTo("/api/payments/booking/" + BOOKING_ID))
                .withHeader("Authorization", equalTo("Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)));
    }

    @Test
    void paymentReadsAllowAdminAndRefuseTechnicalIdentityOrMissingAudience() {
        WIREMOCK.stubFor(get(urlEqualTo("/api/payments/" + PAYMENT_ID))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"" + PAYMENT_ID + "\",\"status\":\"SUCCEEDED\"}")));

        try (McpSyncClient admin = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.ADMIN_TOKEN);
                McpSyncClient technical = McpTestClient.connect(
                        port, "Bearer " + TestJwtDecoderConfiguration.TECHNICAL_TOKEN);
                McpSyncClient mcpOnly = McpTestClient.connect(
                        port, "Bearer " + TestJwtDecoderConfiguration.MCP_ONLY_TOKEN)) {
            var adminRead = admin.callTool(McpTestClient.call("get_payment_status", Map.of("paymentId", PAYMENT_ID)));
            var technicalRead = technical.callTool(McpTestClient.call(
                    "get_payment_status", Map.of("paymentId", PAYMENT_ID)));
            var missingAudience = mcpOnly.callTool(McpTestClient.call(
                    "get_payments_by_booking", Map.of("bookingId", BOOKING_ID)));

            assertThat(adminRead.isError()).isFalse();
            assertThat(McpTestClient.body(technicalRead)).containsEntry("code", "AUTHENTICATION_FAILED");
            assertThat(McpTestClient.body(missingAudience)).containsEntry("code", "AUTHENTICATION_FAILED");
        }
        WIREMOCK.verify(getRequestedFor(urlEqualTo("/api/payments/" + PAYMENT_ID))
                .withHeader("Authorization", equalTo("Bearer " + TestJwtDecoderConfiguration.ADMIN_TOKEN)));
        WIREMOCK.verify(0, getRequestedFor(urlEqualTo("/api/payments/booking/" + BOOKING_ID)));
    }

    @Test
    void paymentReadsSurfaceForbiddenOwnershipWithoutInventingASuccess() {
        WIREMOCK.stubFor(get(urlEqualTo("/api/payments/" + PAYMENT_ID))
                .willReturn(aResponse()
                        .withStatus(403)
                        .withHeader("Content-Type", "application/problem+json")
                        .withBody("{\"detail\":\"Access denied\",\"status\":403,\"title\":\"Forbidden\"}")));

        try (McpSyncClient client = McpTestClient.connect(port, "Bearer " + TestJwtDecoderConfiguration.CUSTOMER_TOKEN)) {
            var result = client.callTool(McpTestClient.call("get_payment_status", Map.of("paymentId", PAYMENT_ID)));

            assertThat(result.isError()).isTrue();
            assertThat(McpTestClient.body(result)).containsEntry("code", "AUTHENTICATION_FAILED");
        }
    }

    @Test
    void publicEventReadsStillDoNotForwardTheTechnicalToken() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v1/events"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"content\":[]}")));

        try (McpSyncClient technical = McpTestClient.connect(
                port, "Bearer " + TestJwtDecoderConfiguration.TECHNICAL_TOKEN)) {
            var result = technical.callTool(McpTestClient.call("search_events", Map.of("q", "jazz")));
            assertThat(result.isError()).isFalse();
            assertThat(McpTestClient.body(result)).containsEntry("status", "OK");
        }
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/api/v1/events")).withHeader("Authorization", absent()));
    }
}
