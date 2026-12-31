package com.ticketflow.bookingservice.service;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.ticketflow.bookingservice.client.EventCapacityClient;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class BookingCustomerEligibilityHttpTest {

    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final UUID TIER_ID = UUID.randomUUID();
    private static final UUID BOOKING_ID = UUID.randomUUID();

    private static final String CUSTOMER_TOKEN = "customer-test-token";
    private static final String EVENT_TOKEN = "event-test-token";

    private static final Map<UUID, Integer> customerStatuses =
            new ConcurrentHashMap<>();

    private static HttpServer server;

    @Autowired
    private BookingCustomerEligibility eligibility;

    @Autowired
    private EventCapacityClient capacityClient;

    @DynamicPropertySource
    static void configureUrls(
            DynamicPropertyRegistry registry
    ) throws IOException {

        server = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0),
                0
        );

        server.createContext("/token", exchange -> {
            try (exchange) {

                String expectedAuthorization = "Basic "
                        + Base64.getEncoder().encodeToString(
                        "booking-service-m2m:test-secret"
                                .getBytes(StandardCharsets.UTF_8)
                );

                if (!"POST".equals(exchange.getRequestMethod())
                        || !expectedAuthorization.equals(
                        exchange.getRequestHeaders()
                                .getFirst("Authorization")
                )) {

                    sendJson(exchange, 401,
                            "{\"error\":\"invalid_client\"}");

                    return;
                }

                String requestBody = new String(
                        exchange.getRequestBody().readAllBytes(),
                        StandardCharsets.UTF_8
                );

                Map<String, String> parameters =
                        decodeForm(requestBody);

                if (!"client_credentials".equals(
                        parameters.get("grant_type"))
                        || parameters.containsKey("client_secret")) {

                    sendJson(exchange, 400,
                            "{\"error\":\"invalid_request\"}");

                    return;
                }

                Set<String> scopes = Set.copyOf(
                        Arrays.asList(
                                parameters.getOrDefault("scope", "")
                                        .split("\\s+")
                        )
                );

                String token;

                if (scopes.equals(Set.of("customer-api", "roles"))) {

                    token = CUSTOMER_TOKEN;

                } else if (scopes.equals(Set.of("event-api"))) {

                    token = EVENT_TOKEN;

                } else {

                    sendJson(exchange, 400,
                            "{\"error\":\"invalid_scope\"}");

                    return;
                }

                sendJson(exchange, 200, """
                        {
                          "access_token": "%s",
                          "token_type": "Bearer",
                          "expires_in": 300
                        }
                        """.formatted(token));
            }
        });

        server.createContext(
                "/api/v1/internal/customers/",
                exchange -> {

                    try (exchange) {

                        if (!"GET".equals(exchange.getRequestMethod())
                                || !List.of("Bearer " + CUSTOMER_TOKEN)
                                .equals(exchange.getRequestHeaders()
                                        .get("Authorization"))) {

                            sendJson(exchange, 401,
                                    "{\"code\":\"UNAUTHORIZED\"}");

                            return;
                        }

                        String[] parts = exchange.getRequestURI()
                                .getPath().split("/");

                        if (parts.length != 7
                                || !"eligibility".equals(parts[6])) {

                            sendJson(exchange, 404,
                                    "{\"code\":\"NOT_FOUND\"}");

                            return;
                        }

                        UUID customerId = UUID.fromString(parts[5]);

                        int status = customerStatuses.getOrDefault(
                                customerId, 200
                        );

                        if (status != 200) {

                            sendJson(exchange, status,
                                    "{\"code\":\"CUSTOMER_ERROR\"}");

                            return;
                        }

                        sendJson(exchange, 200, """
                                {
                                  "customerId": "%s",
                                  "eligible": true
                                }
                                """.formatted(customerId));
                    }
                }
        );

        server.createContext(
                "/api/v1/internal/events/" + EVENT_ID
                        + "/capacity/reservations",
                exchange -> {

                    try (exchange) {

                        if (!"POST".equals(exchange.getRequestMethod())
                                || !List.of("Bearer " + EVENT_TOKEN)
                                .equals(exchange.getRequestHeaders()
                                        .get("Authorization"))) {

                            sendJson(exchange, 401,
                                    "{\"code\":\"UNAUTHORIZED\"}");

                            return;
                        }

                        sendJson(exchange, 201, """
                                {
                                  "bookingId": "%s",
                                  "eventId": "%s",
                                  "status": "RESERVED",
                                  "lines": [
                                    {
                                      "ticketTierId": "%s",
                                      "quantity": 2,
                                      "availableCapacity": 48
                                    }
                                  ]
                                }
                                """.formatted(
                                BOOKING_ID, EVENT_ID, TIER_ID
                        ));
                    }
                }
        );

        server.start();

        String baseUrl = "http://127.0.0.1:"
                + server.getAddress().getPort();

        registry.add(
                "spring.cloud.openfeign.client.config.customerEligibilityClient.url",
                () -> baseUrl
        );

        registry.add(
                "spring.cloud.openfeign.client.config.eventCapacityClient.url",
                () -> baseUrl
        );

        registry.add(
                "spring.security.oauth2.client.provider.keycloak.token-uri",
                () -> baseUrl + "/token"
        );
    }

    @AfterAll
    static void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void utiliseLeJetonM2MDedieACustomer() {

        assertDoesNotThrow(
                () -> eligibility.requireEligible(UUID.randomUUID())
        );
    }

    @Test
    void separeLesJetonsCustomerEtEvent() {

        assertDoesNotThrow(
                () -> eligibility.requireEligible(UUID.randomUUID())
        );

        var request = new EventCapacityClient.CapacityRequest(
                BOOKING_ID,
                List.of(
                        new EventCapacityClient.CapacityLine(TIER_ID, 2)
                )
        );

        var response = capacityClient.reserve(EVENT_ID, request);

        assertEquals("RESERVED", response.status());
        assertEquals(BOOKING_ID, response.bookingId());
        assertEquals(EVENT_ID, response.eventId());

        assertDoesNotThrow(
                () -> eligibility.requireEligible(UUID.randomUUID())
        );
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 404, 500, 503})
    void traduitLesErreursHttpCustomer(int status) {

        UUID customerId = UUID.randomUUID();

        customerStatuses.put(customerId, status);

        try {

            var error = assertThrows(
                    BookingCreationRules.Violation.class,
                    () -> eligibility.requireEligible(customerId)
            );

            String expectedCode = switch (status) {
                case 401, 403 -> "CUSTOMER_AUTHENTICATION_FAILED";
                case 404 -> "CUSTOMER_NOT_FOUND";
                default -> "DEPENDENCY_UNAVAILABLE";
            };

            assertEquals(expectedCode, error.code());

        } finally {
            customerStatuses.remove(customerId);
        }
    }

    private static Map<String, String> decodeForm(String body) {

        Map<String, String> result = new HashMap<>();

        for (String element : body.split("&")) {

            String[] pair = element.split("=", 2);

            if (pair.length == 2) {

                result.put(
                        URLDecoder.decode(
                                pair[0], StandardCharsets.UTF_8
                        ),
                        URLDecoder.decode(
                                pair[1], StandardCharsets.UTF_8
                        )
                );
            }
        }

        return result;
    }

    private static void sendJson(
            HttpExchange exchange,
            int status,
            String body
    ) throws IOException {

        byte[] content = body.getBytes(StandardCharsets.UTF_8);

        exchange.getResponseHeaders().set(
                "Content-Type", "application/json"
        );

        exchange.sendResponseHeaders(status, content.length);
        exchange.getResponseBody().write(content);
    }
}