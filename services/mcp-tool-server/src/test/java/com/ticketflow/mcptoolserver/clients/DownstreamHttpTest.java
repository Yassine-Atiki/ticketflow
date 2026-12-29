package com.ticketflow.mcptoolserver.clients;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.ticketflow.mcptoolserver.config.DownstreamServicesProperties;
import com.ticketflow.mcptoolserver.config.DownstreamServicesProperties.Operation;
import com.ticketflow.mcptoolserver.exceptions.ToolFailureException;
import com.ticketflow.mcptoolserver.security.CallerContext;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DownstreamHttpTest {

    private static final CallerContext CUSTOMER = CallerContext.customer(
            "Bearer test-token", "mcp-tool-server", "customer-service", "ticket-service", "booking-service");

    private WireMockServer wireMock;

    @BeforeEach
    void start() {
        wireMock = new WireMockServer(wireMockConfig().dynamicPort());
        wireMock.start();
    }

    @AfterEach
    void stop() {
        wireMock.stop();
    }

    @Test
    void doesNotCallAServiceWhoseContractIsNotConfirmed() {
        DownstreamHttp http = client(false, Duration.ofSeconds(2));

        assertThatThrownBy(() -> http.invoke("event", "search", Map.of(), Map.of("q", "jazz"), CallerContext.anonymous(), null))
                .isInstanceOf(ToolFailureException.class)
                .extracting(ex -> ((ToolFailureException) ex).failure().code())
                .isEqualTo("CONTRACT_NOT_CONFIRMED");
        wireMock.verify(0, getRequestedFor(urlEqualTo("/api/v1/events?q=jazz")));
    }

    @Test
    void sensitiveWritesStayBlockedEvenWhenTheContractFlagIsTrue() {
        DownstreamServicesProperties properties = new DownstreamServicesProperties();
        properties.getBooking().setBaseUrl(wireMock.baseUrl());
        properties.getBooking().getOperations().put("create", operation("POST", "/api/v1/bookings", true));
        DownstreamHttp http = new DownstreamHttp(properties);

        assertThatThrownBy(() -> http.invoke(
                "booking", "create", Map.of(), Map.of("eventId", "evt-1"), CUSTOMER, "idem-1"))
                .isInstanceOf(ToolFailureException.class)
                .extracting(ex -> ((ToolFailureException) ex).failure().code())
                .isEqualTo("CONFIRMATION_UNAVAILABLE");
        wireMock.verify(0, postRequestedFor(urlEqualTo("/api/v1/bookings")));
    }

    @Test
    void redactsTicketControlCodeFromASuccessfulBody() {
        wireMock.stubFor(get(urlEqualTo("/api/v1/me/tickets/7d09ea60-5ba3-4a39-a13b-d5b15055f39c"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"ticketId":"7d09ea60-5ba3-4a39-a13b-d5b15055f39c","status":"ISSUED","controlCode":"tkt_secret"}
                                """)));
        DownstreamServicesProperties properties = new DownstreamServicesProperties();
        properties.getTicket().setBaseUrl(wireMock.baseUrl());
        properties.getTicket().setConnectTimeout(Duration.ofMillis(500));
        properties.getTicket().setResponseTimeout(Duration.ofSeconds(2));
        properties.getTicket().setAudience("ticket-service");
        properties.getTicket().setForwardAuthorization(true);
        properties.getTicket().getOperations().put(
                "detail",
                operation("GET", "/api/v1/me/tickets/{ticketId}", true));
        DownstreamHttp http = new DownstreamHttp(properties);

        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) http.invoke(
                "ticket",
                "detail",
                Map.of("ticketId", "7d09ea60-5ba3-4a39-a13b-d5b15055f39c"),
                Map.of(),
                CUSTOMER,
                null);

        assertThat(body).containsEntry("status", "ISSUED");
        assertThat(body).containsEntry("controlCode", "[redacted]");
    }

    @Test
    void returnsTheCustomerProfileAndForwardsAuthorizationWhenTheAudienceMatches() {
        wireMock.stubFor(get(urlEqualTo("/api/customers/me"))
                .withHeader("Authorization", equalTo("Bearer test-token"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"id":42,"firstName":"Sara","lastName":"Idrissi","email":"sara@example.com","phone":"+212600000000"}
                                """)));
        DownstreamHttp http = client(true, Duration.ofSeconds(2));

        Object body = http.invoke("customer", "profile", Map.of(), Map.of(), CUSTOMER, null);

        assertThat(body).isEqualTo(Map.of(
                "id", 42,
                "firstName", "Sara",
                "lastName", "Idrissi",
                "email", "sara@example.com",
                "phone", "+212600000000"));
    }

    @Test
    void doesNotForwardATokenWhoseAudienceDoesNotMatchTheTargetService() {
        DownstreamHttp http = client(true, Duration.ofSeconds(2));
        CallerContext mcpOnly = CallerContext.customer("Bearer mcp-only", "mcp-tool-server");

        assertThatThrownBy(() -> http.invoke("customer", "profile", Map.of(), Map.of(), mcpOnly, null))
                .isInstanceOf(ToolFailureException.class)
                .extracting(ex -> ((ToolFailureException) ex).failure().code())
                .isEqualTo("AUTHENTICATION_FAILED");
        wireMock.verify(0, getRequestedFor(urlEqualTo("/api/customers/me")));
    }

    @Test
    void eventSearchDoesNotForwardTheCallerToken() {
        wireMock.stubFor(get(urlEqualTo("/api/v1/events?q=jazz"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"content\":[]}")));
        DownstreamHttp http = client(true, Duration.ofSeconds(2));

        http.invoke("event", "search", Map.of(), Map.of("q", "jazz"), CUSTOMER, null);

        wireMock.verify(getRequestedFor(urlEqualTo("/api/v1/events?q=jazz")).withHeader("Authorization", absent()));
    }

    @Test
    void reportsAuthenticationFailureWithoutTheResponseBody() {
        wireMock.stubFor(get(urlEqualTo("/api/customers/me"))
                .willReturn(aResponse().withStatus(401).withBody("{\"token\":\"super-secret\"}")));
        DownstreamHttp http = client(true, Duration.ofSeconds(2));

        assertThatThrownBy(() -> http.invoke("customer", "profile", Map.of(), Map.of(), CUSTOMER, null))
                .isInstanceOf(ToolFailureException.class)
                .satisfies(ex -> {
                    var failure = ((ToolFailureException) ex).failure();
                    assertThat(failure.code()).isEqualTo("AUTHENTICATION_FAILED");
                    assertThat(failure.httpStatus()).isEqualTo(401);
                    assertThat(failure.message()).doesNotContain("super-secret");
                });
    }

    @Test
    void reportsHttpErrorsFromProblemDetails() {
        wireMock.stubFor(get(urlEqualTo("/api/v1/bookings/b3e1f9a0-1c2d-4e5f-8a9b-0c1d2e3f4a5b"))
                .willReturn(aResponse()
                        .withStatus(409)
                        .withHeader("Content-Type", "application/problem+json")
                        .withBody("{\"title\":\"Conflict\",\"detail\":\"Booking is not payable\"}")));
        DownstreamServicesProperties properties = new DownstreamServicesProperties();
        properties.getBooking().setBaseUrl(wireMock.baseUrl());
        properties.getBooking().setAudience("booking-service");
        properties.getBooking().setForwardAuthorization(true);
        properties.getBooking().getOperations().put(
                "status", operation("GET", "/api/v1/bookings/{id}", true));
        DownstreamHttp http = new DownstreamHttp(properties);

        assertThatThrownBy(() -> http.invoke(
                "booking",
                "status",
                Map.of("id", "b3e1f9a0-1c2d-4e5f-8a9b-0c1d2e3f4a5b"),
                Map.of(),
                CUSTOMER,
                null))
                .isInstanceOf(ToolFailureException.class)
                .satisfies(ex -> {
                    var failure = ((ToolFailureException) ex).failure();
                    assertThat(failure.code()).isEqualTo("DOWNSTREAM_HTTP_ERROR");
                    assertThat(failure.httpStatus()).isEqualTo(409);
                    assertThat(failure.message()).contains("Booking is not payable");
                });
    }

    @Test
    void reportsATimeoutWithoutTurningItIntoSuccess() {
        wireMock.stubFor(get(urlEqualTo("/api/payments/pay-1"))
                .willReturn(aResponse()
                        .withFixedDelay(2_000)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"status\":\"CAPTURED\"}")));
        DownstreamHttp http = client(true, Duration.ofMillis(300));

        assertThatThrownBy(() -> http.invoke(
                "payment", "status", Map.of("paymentId", "pay-1"), Map.of(), CallerContext.anonymous(), null))
                .isInstanceOf(ToolFailureException.class)
                .extracting(ex -> ((ToolFailureException) ex).failure().code())
                .isEqualTo("DOWNSTREAM_TIMEOUT");
    }

    @Test
    void redactsCredentialFieldsFromASuccessfulPayload() {
        wireMock.stubFor(get(urlEqualTo("/api/payments/pay-1"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"paymentId\":\"pay-1\",\"status\":\"PENDING\",\"cardNumber\":\"4242\"}")));
        DownstreamHttp http = client(true, Duration.ofSeconds(2));

        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) http.invoke(
                "payment", "status", Map.of("paymentId", "pay-1"), Map.of(), CallerContext.anonymous(), null);

        assertThat(body).containsEntry("status", "PENDING");
        assertThat(body).containsEntry("cardNumber", "[redacted]");
    }

    private DownstreamHttp client(boolean contractConfirmed, Duration responseTimeout) {
        DownstreamServicesProperties properties = new DownstreamServicesProperties();
        configure(properties.getCustomer(), "/api/customers/me", "GET", contractConfirmed, responseTimeout, Map.of(), Map.of());
        properties.getCustomer().setAudience("customer-service");
        properties.getCustomer().setForwardAuthorization(true);
        configure(properties.getPayment(), "/api/payments/{paymentId}", "GET", contractConfirmed, responseTimeout, Map.of(), Map.of());
        properties.getPayment().setForwardAuthorization(false);
        configure(properties.getEvent(), "/api/v1/events", "GET", contractConfirmed, responseTimeout, Map.of("q", "q"), Map.of());
        properties.getEvent().setForwardAuthorization(false);
        return new DownstreamHttp(properties);
    }

    private void configure(
            DownstreamServicesProperties.Service service,
            String path,
            String method,
            boolean contractConfirmed,
            Duration responseTimeout,
            Map<String, String> query,
            Map<String, String> body) {
        service.setBaseUrl(wireMock.baseUrl());
        service.setConnectTimeout(Duration.ofMillis(500));
        service.setResponseTimeout(responseTimeout);
        service.setIdempotencyHeader("Idempotency-Key");
        String operationName = path.contains("customers") ? "profile" : path.contains("payments/{") ? "status" : "search";
        service.getOperations().put(operationName, operation(method, path, contractConfirmed, query, body));
    }

    private static Operation operation(String method, String path, boolean contractConfirmed) {
        return operation(method, path, contractConfirmed, Map.of(), Map.of());
    }

    private static Operation operation(
            String method,
            String path,
            boolean contractConfirmed,
            Map<String, String> query,
            Map<String, String> body) {
        Operation operation = new Operation();
        operation.setMethod(method);
        operation.setPath(path);
        operation.setContractConfirmed(contractConfirmed);
        operation.setQuery(query);
        operation.setBody(body);
        return operation;
    }
}
