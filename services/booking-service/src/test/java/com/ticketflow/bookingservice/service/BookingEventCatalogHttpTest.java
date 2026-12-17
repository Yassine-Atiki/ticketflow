package com.ticketflow.bookingservice.service;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.ticketflow.bookingservice.dto.CreateBookingRequest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import com.ticketflow.bookingservice.client.EventCapacityClient;
import java.util.List;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class BookingEventCatalogHttpTest {

    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final UUID TIER_ID = UUID.randomUUID();
    private static final UUID BOOKING_ID = UUID.randomUUID();

    private static HttpServer server;

    @DynamicPropertySource
    static void configureEventUrl(DynamicPropertyRegistry registry) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/events/", exchange -> {
            try (exchange) {
                String path = "/api/v1/events/" + EVENT_ID;
                if (!"GET".equals(exchange.getRequestMethod())
                        || !path.equals(exchange.getRequestURI().getPath())) {
                    exchange.sendResponseHeaders(404, -1);
                    return;
                }

                byte[] body = """
                        {
                          "status": "PUBLISHED",
                          "tiers": [
                            {"id": "%s", "price": 150.00, "currency": "MAD"}
                          ]
                        }
                        """.formatted(TIER_ID).getBytes(StandardCharsets.UTF_8);

                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });

        server.createContext("/api/v1/internal/events/" + EVENT_ID + "/capacity/reservations",
                exchange -> {
                    try (exchange) {
                        String expectedPath =
                                "/api/v1/internal/events/" + EVENT_ID + "/capacity/reservations";
                        String body = new String(
                                exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8
                        ).replaceAll("\\s+", "");

                        if (!"POST".equals(exchange.getRequestMethod())
                                || !expectedPath.equals(exchange.getRequestURI().getPath())
                                || !body.contains("\"bookingId\":\"" + BOOKING_ID + "\"")
                                || !body.contains("\"ticketTierId\":\"" + TIER_ID + "\"")
                                || !body.contains("\"quantity\":2")) {
                            exchange.sendResponseHeaders(400, -1);
                            return;
                        }

                        byte[] response = """
                        {
                          "bookingId": "%s",
                          "eventId": "%s",
                          "status": "RESERVED",
                          "lines": [
                            {"ticketTierId": "%s", "quantity": 2, "availableCapacity": 8}
                          ]
                        }
                        """.formatted(BOOKING_ID, EVENT_ID, TIER_ID)
                                .getBytes(StandardCharsets.UTF_8);

                        exchange.getResponseHeaders().set("Content-Type", "application/json");
                        exchange.sendResponseHeaders(201, response.length);
                        exchange.getResponseBody().write(response);
                    }
                });

        server.createContext("/api/v1/internal/events/" + CONFLICT_EVENT_ID + "/capacity/reservations",
                exchange -> {
                    try (exchange) {
                        String requestBody = new String(
                                exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8
                        ).replaceAll("\\s+", "");

                        String code = requestBody.contains(INSUFFICIENT_BOOKING_ID.toString())
                                ? "INSUFFICIENT_CAPACITY"
                                : "IDEMPOTENCY_CONFLICT";

                        byte[] response = """
                        {"code": "%s"}
                        """.formatted(code).getBytes(StandardCharsets.UTF_8);

                        exchange.getResponseHeaders().set("Content-Type", "application/json");
                        exchange.sendResponseHeaders(409, response.length);
                        exchange.getResponseBody().write(response);
                    }
                });

        String releasePath = "/api/v1/internal/events/" + EVENT_ID
                + "/capacity/reservations/" + BOOKING_ID;

        server.createContext(releasePath, exchange -> {
            try (exchange) {
                if (!"DELETE".equals(exchange.getRequestMethod())
                        || !releasePath.equals(exchange.getRequestURI().getPath())
                        || exchange.getRequestBody().read() != -1) {
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }

                byte[] response = """
                {
                  "bookingId": "%s",
                  "eventId": "%s",
                  "status": "RELEASED",
                  "lines": [
                    {"ticketTierId": "%s", "quantity": 2, "availableCapacity": 10}
                  ]
                }
                """.formatted(BOOKING_ID, EVENT_ID, TIER_ID)
                        .getBytes(StandardCharsets.UTF_8);

                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });


        server.start();

        registry.add(
                "spring.cloud.openfeign.client.config.eventCatalogClient.url",
                () -> "http://127.0.0.1:" + server.getAddress().getPort()
        );

        registry.add(
                "spring.cloud.openfeign.client.config.eventCapacityClient.url",
                () -> "http://127.0.0.1:" + server.getAddress().getPort()
        );
    }

    @AfterAll
    static void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Autowired
    private BookingEventCatalog catalog;

    @Test
    void litLeTarifRenvoyeParHttp() {
        var price = catalog.getPrices(EVENT_ID).get(TIER_ID);

        assertEquals(new BookingPricing.TierPrice(new BigDecimal("150.00"), "MAD"), price);
    }

    @Test
    void traduitUn404EnEvenementIntrouvable() {
        var error = assertThrows(
                BookingCreationRules.Violation.class,
                () -> catalog.getPrices(UUID.randomUUID())
        );

        assertEquals("EVENT_NOT_FOUND", error.code());
    }

    @Autowired
    private EventCapacityClient capacityClient;

    @Test
    void envoieLaDemandeDeRetenueEtLitLaConfirmation() {
        var request = new EventCapacityClient.CapacityRequest(
                BOOKING_ID,
                List.of(new EventCapacityClient.CapacityLine(TIER_ID, 2))
        );

        var response = capacityClient.reserve(EVENT_ID, request);

        assertEquals(BOOKING_ID, response.bookingId());
        assertEquals(EVENT_ID, response.eventId());
        assertEquals("RESERVED", response.status());
        assertEquals(
                List.of(new EventCapacityClient.ReservedLine(TIER_ID, 2, 8)),
                response.lines()
        );
    }

    private static final UUID CONFLICT_EVENT_ID = UUID.randomUUID();
    private static final UUID INSUFFICIENT_BOOKING_ID = UUID.randomUUID();
    private static final UUID CONFLICT_BOOKING_ID = UUID.randomUUID();

    @Autowired
    private BookingCapacity bookingCapacity;

    @ParameterizedTest
    @ValueSource(strings = {"INSUFFICIENT_CAPACITY", "IDEMPOTENCY_CONFLICT"})
    void distingueLesDeuxRefusDeRetenue(String expectedCode) {
        UUID bookingId = "INSUFFICIENT_CAPACITY".equals(expectedCode)
                ? INSUFFICIENT_BOOKING_ID
                : CONFLICT_BOOKING_ID;

        var request = new CreateBookingRequest(
                CONFLICT_EVENT_ID,
                List.of(new CreateBookingRequest.Line(TIER_ID, 2))
        );

        var error = assertThrows(
                BookingCreationRules.Violation.class,
                () -> bookingCapacity.reserve(bookingId, request)
        );

        assertEquals(expectedCode, error.code());
    }

    @Test
    void libereLesPlacesAvecLesIdentifiantsDeLaRetenue() {
        assertDoesNotThrow(() -> bookingCapacity.release(EVENT_ID, BOOKING_ID));
    }

}