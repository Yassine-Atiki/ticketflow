package com.ticketflow.bookingservice.service;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.ticketflow.bookingservice.client.EventCapacityClient;
import com.ticketflow.bookingservice.dto.CreateBookingRequest;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.time.Instant;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.security.oauth2.client.ClientAuthorizationException;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class BookingEventCatalogHttpTest {

    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final UUID TIER_ID = UUID.randomUUID();
    private static final UUID BOOKING_ID = UUID.randomUUID();

    private static final UUID MISSING_BOOKING_ID = UUID.randomUUID();
    private static final UUID UNKNOWN_BOOKING_ID = UUID.randomUUID();
    private static final UUID INVALID_RESPONSE_BOOKING_ID = UUID.randomUUID();

    private static final UUID NO_CONTENT_BOOKING_ID = UUID.randomUUID();
    private static final UUID EMPTY_BODY_BOOKING_ID = UUID.randomUUID();
    private static final UUID ALREADY_RELEASED_BOOKING_ID = UUID.randomUUID();

    private static final UUID CONFLICT_EVENT_ID = UUID.randomUUID();
    private static final UUID INSUFFICIENT_BOOKING_ID = UUID.randomUUID();
    private static final UUID CONFLICT_BOOKING_ID = UUID.randomUUID();
    private static final UUID ALREADY_RELEASED_RESERVE_BOOKING_ID = UUID.randomUUID();

    private static final String TEST_ACCESS_TOKEN =
            "booking-m2m-test-token";

    private static final AtomicInteger TOKEN_REQUESTS =
            new AtomicInteger();

    private static HttpServer server;

    private static final AtomicBoolean KEYCLOAK_AVAILABLE = new AtomicBoolean(true);
    private static final AtomicInteger CAPACITY_REQUESTS = new AtomicInteger();
    @Autowired
    private BookingEventCatalog catalog;

    @Autowired
    private EventCapacityClient capacityClient;

    @Autowired
    private BookingCapacity bookingCapacity;

    @Autowired
    private OAuth2AuthorizedClientService authorizedClientService;

    @DynamicPropertySource
    static void configureEventUrl(
            DynamicPropertyRegistry registry) throws IOException {

        server = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0), 0
        );

        // ==========================================
        // 1. Simulation du serveur OAuth2 Keycloak
        // ==========================================

        server.createContext("/token", exchange -> {
            try (exchange) {
                if (!KEYCLOAK_AVAILABLE.get()) {
                    sendJson(exchange, 503, """
            {"error":"temporarily_unavailable"}
            """);
                    return;
                }

                String requestBody = new String(
                        exchange.getRequestBody().readAllBytes(),
                        StandardCharsets.UTF_8
                );

                String expectedAuthorization = "Basic "
                        + java.util.Base64.getEncoder().encodeToString(
                                "booking-service-m2m:test-secret"
                                        .getBytes(StandardCharsets.UTF_8)
                        );

                List<String> parameters = List.of(requestBody.split("&"));

                if (!"POST".equals(exchange.getRequestMethod())
                        || !"/token".equals(exchange.getRequestURI().getPath())
                        || !parameters.contains("grant_type=client_credentials")
                        || !parameters.contains("scope=event-api")
                        || !expectedAuthorization.equals(
                                exchange.getRequestHeaders().getFirst("Authorization"))
                        || parameters.stream().anyMatch(
                                parameter -> parameter.startsWith("client_secret="))) {

                    sendJson(exchange, 400, """
                            {"error":"invalid_request"}
                            """);
                    return;
                }

                TOKEN_REQUESTS.incrementAndGet();

                sendJson(exchange, 200, """
                        {
                          "access_token": "%s",
                          "token_type": "Bearer",
                          "expires_in": 3600
                        }
                        """.formatted(TEST_ACCESS_TOKEN));
            }
        });

        // ==========================================
        // 2. Simulation du catalogue public Event
        // ==========================================

        server.createContext("/api/v1/events/", exchange -> {
            try (exchange) {

                // Le catalogue public ne doit pas recevoir
                // le jeton M2M de Booking.
                if (exchange.getRequestHeaders()
                        .getFirst("Authorization") != null) {

                    exchange.sendResponseHeaders(400, -1);
                    return;
                }

                String path = "/api/v1/events/" + EVENT_ID;

                if (!"GET".equals(exchange.getRequestMethod())
                        || !path.equals(
                        exchange.getRequestURI().getPath())) {

                    exchange.sendResponseHeaders(404, -1);
                    return;
                }

                sendJson(exchange, 200, """
                        {
                          "status": "PUBLISHED",
                          "tiers": [
                            {
                              "id": "%s",
                              "price": 150.00,
                              "currency": "MAD"
                            }
                          ]
                        }
                        """.formatted(TIER_ID));
            }
        });

        // ==========================================
        // 3. Simulation de la reservation des places
        // ==========================================

        server.createContext(
                "/api/v1/internal/events/" + EVENT_ID
                        + "/capacity/reservations",

                exchange -> {
                    try (exchange) {
                        CAPACITY_REQUESTS.incrementAndGet();

                        if (!hasValidAuthorization(exchange)) {
                            exchange.sendResponseHeaders(401, -1);
                            return;
                        }

                        String expectedPath =
                                "/api/v1/internal/events/" + EVENT_ID
                                        + "/capacity/reservations";

                        String body = new String(
                                exchange.getRequestBody().readAllBytes(),
                                StandardCharsets.UTF_8
                        ).replaceAll("\\s+", "");

                        if (!"POST".equals(exchange.getRequestMethod())
                                || !expectedPath.equals(
                                exchange.getRequestURI().getPath())
                                || !body.contains(
                                "\"bookingId\":\"" + BOOKING_ID + "\"")
                                || !body.contains(
                                "\"ticketTierId\":\"" + TIER_ID + "\"")
                                || !body.contains("\"quantity\":2")) {

                            exchange.sendResponseHeaders(400, -1);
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
                                      "availableCapacity": 8
                                    }
                                  ]
                                }
                                """.formatted(
                                BOOKING_ID, EVENT_ID, TIER_ID
                        ));
                    }
                }
        );

        // ==========================================
        // 4. Simulation des conflits de reservation
        // ==========================================

        server.createContext(
                "/api/v1/internal/events/" + CONFLICT_EVENT_ID
                        + "/capacity/reservations",

                exchange -> {
                    try (exchange) {
                        CAPACITY_REQUESTS.incrementAndGet();

                        if (!hasValidAuthorization(exchange)) {
                            exchange.sendResponseHeaders(401, -1);
                            return;
                        }

                        String expectedPath =
                                "/api/v1/internal/events/"
                                        + CONFLICT_EVENT_ID
                                        + "/capacity/reservations";

                        if (!"POST".equals(exchange.getRequestMethod())
                                || !expectedPath.equals(
                                exchange.getRequestURI().getPath())) {

                            exchange.sendResponseHeaders(400, -1);
                            return;
                        }

                        String requestBody = new String(
                                exchange.getRequestBody().readAllBytes(),
                                StandardCharsets.UTF_8
                        ).replaceAll("\\s+", "");

                        String code;

                        if (requestBody.contains(
                                INSUFFICIENT_BOOKING_ID.toString())) {

                            code = "INSUFFICIENT_CAPACITY";

                        } else if (requestBody.contains(
                                CONFLICT_BOOKING_ID.toString())) {

                            code = "IDEMPOTENCY_CONFLICT";

                        } else if (requestBody.contains(
                                ALREADY_RELEASED_RESERVE_BOOKING_ID.toString())) {

                            code = "RESERVATION_ALREADY_RELEASED";

                        } else {

                            exchange.sendResponseHeaders(400, -1);
                            return;
                        }

                        sendJson(exchange, 409, """
                                {"code": "%s"}
                                """.formatted(code));
                    }
                }
        );

        // ==========================================
        // 5. Simulation de la liberation des places
        // ==========================================

        String releasePath =
                "/api/v1/internal/events/" + EVENT_ID
                        + "/capacity/reservations/" + BOOKING_ID;

        server.createContext(releasePath, exchange -> {
            try (exchange) {
                CAPACITY_REQUESTS.incrementAndGet();

                if (!hasValidAuthorization(exchange)) {
                    exchange.sendResponseHeaders(401, -1);
                    return;
                }

                if (!"DELETE".equals(exchange.getRequestMethod())
                        || !releasePath.equals(
                        exchange.getRequestURI().getPath())
                        || exchange.getRequestBody().read() != -1) {

                    exchange.sendResponseHeaders(400, -1);
                    return;
                }

                sendJson(exchange, 200, """
                        {
                          "bookingId": "%s",
                          "eventId": "%s",
                          "status": "RELEASED",
                          "lines": [
                            {
                              "ticketTierId": "%s",
                              "quantity": 2,
                              "availableCapacity": 10
                            }
                          ]
                        }
                        """.formatted(
                        BOOKING_ID, EVENT_ID, TIER_ID
                ));
            }
        });

        // Simulation des erreurs de liberation HTTP 404.
        registerMissingRelease(MISSING_BOOKING_ID, """
                {"code":"NOT_FOUND","message":"Réservation introuvable."}
                """);
        registerMissingRelease(UNKNOWN_BOOKING_ID, """
                {"code":"NOT_FOUND","message":"Événement introuvable."}
                """);
        registerMissingRelease(INVALID_RESPONSE_BOOKING_ID, "invalid-json");

        // Liberation confirmee par un HTTP 204 sans corps.
        registerStatusOnlyRelease(NO_CONTENT_BOOKING_ID, 204);

        // HTTP 200 sans corps : la liberation n'est pas confirmee.
        registerStatusOnlyRelease(EMPTY_BODY_BOOKING_ID, 200);

        // HTTP 409 RESERVATION_ALREADY_RELEASED : reserve-side refusal only;
        // a release call receiving this status is not a confirmation.
        registerAlreadyReleasedRelease(ALREADY_RELEASED_BOOKING_ID);

        server.start();

        // ==========================================
        // 6. Configuration dynamique des URL
        // ==========================================

        String baseUrl =
                "http://127.0.0.1:" + server.getAddress().getPort();

        registry.add(
                "spring.cloud.openfeign.client.config.eventCatalogClient.url",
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

    // ==========================================
    // Methodes utilitaires
    // ==========================================

    private static void registerMissingRelease(UUID bookingId, String json) {
        String path = "/api/v1/internal/events/" + EVENT_ID
                + "/capacity/reservations/" + bookingId;
        server.createContext(path, exchange -> {
            try (exchange) {
                CAPACITY_REQUESTS.incrementAndGet();
                if (!hasValidAuthorization(exchange)) {
                    exchange.sendResponseHeaders(401, -1);
                    return;
                }
                if (!"DELETE".equals(exchange.getRequestMethod())
                        || !path.equals(exchange.getRequestURI().getPath())
                        || exchange.getRequestBody().read() != -1) {
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }
                sendJson(exchange, 404, json);
            }
        });
    }

    private static void registerStatusOnlyRelease(UUID bookingId, int status) {
        String path = "/api/v1/internal/events/" + EVENT_ID
                + "/capacity/reservations/" + bookingId;
        server.createContext(path, exchange -> {
            try (exchange) {
                CAPACITY_REQUESTS.incrementAndGet();
                if (!hasValidAuthorization(exchange)) {
                    exchange.sendResponseHeaders(401, -1);
                    return;
                }
                if (!"DELETE".equals(exchange.getRequestMethod())
                        || !path.equals(exchange.getRequestURI().getPath())
                        || exchange.getRequestBody().read() != -1) {
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }
                exchange.sendResponseHeaders(status, -1);
            }
        });
    }

    private static void registerAlreadyReleasedRelease(UUID bookingId) {
        String path = "/api/v1/internal/events/" + EVENT_ID
                + "/capacity/reservations/" + bookingId;
        server.createContext(path, exchange -> {
            try (exchange) {
                CAPACITY_REQUESTS.incrementAndGet();
                if (!hasValidAuthorization(exchange)) {
                    exchange.sendResponseHeaders(401, -1);
                    return;
                }
                if (!"DELETE".equals(exchange.getRequestMethod())
                        || !path.equals(exchange.getRequestURI().getPath())
                        || exchange.getRequestBody().read() != -1) {
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }
                sendJson(exchange, 409, """
                        {"code": "RESERVATION_ALREADY_RELEASED"}
                        """);
            }
        });
    }

    private static boolean hasValidAuthorization(
            HttpExchange exchange) {

        return List.of("Bearer " + TEST_ACCESS_TOKEN).equals(
                exchange.getRequestHeaders().get("Authorization")
        );
    }

    private static void sendJson(
            HttpExchange exchange,
            int status,
            String json) throws IOException {

        byte[] body = json.getBytes(StandardCharsets.UTF_8);

        exchange.getResponseHeaders().set(
                "Content-Type", "application/json"
        );

        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
    }

    @AfterAll
    static void stopServer() {

        if (server != null) {
            server.stop(0);
        }
    }

    // ==========================================
    // TEST 1 : Lecture du tarif
    // ==========================================

    @Test
    void litLeTarifRenvoyeParHttp() {

        var price = catalog.getPrices(EVENT_ID).get(TIER_ID);

        assertEquals(
                new BookingPricing.TierPrice(
                        new BigDecimal("150.00"), "MAD"
                ),
                price
        );
    }

    // ==========================================
    // TEST 2 : Evenement introuvable
    // ==========================================

    @Test
    void traduitUn404EnEvenementIntrouvable() {

        var error = assertThrows(
                BookingCreationRules.Violation.class,
                () -> catalog.getPrices(UUID.randomUUID())
        );

        assertEquals("EVENT_NOT_FOUND", error.code());
    }

    // ==========================================
    // TEST 3 : Reservation avec authentification
    // ==========================================

    @Test
    void envoieLaDemandeDeRetenueEtLitLaConfirmation() {

        var request = new EventCapacityClient.CapacityRequest(
                BOOKING_ID,
                List.of(
                        new EventCapacityClient.CapacityLine(TIER_ID, 2)
                )
        );

        var response = capacityClient.reserve(EVENT_ID, request);

        assertEquals(BOOKING_ID, response.bookingId());
        assertEquals(EVENT_ID, response.eventId());
        assertEquals("RESERVED", response.status());

        assertEquals(
                List.of(
                        new EventCapacityClient.ReservedLine(TIER_ID, 2, 8)
                ),
                response.lines()
        );
    }

    // ==========================================
    // TESTS 4 et 5 : Refus de reservation
    // ==========================================

    @ParameterizedTest
    @ValueSource(strings = {
            "INSUFFICIENT_CAPACITY",
            "IDEMPOTENCY_CONFLICT",
            "RESERVATION_ALREADY_RELEASED"
    })
    void distingueLesRefusDeRetenue(String expectedCode) {

        UUID bookingId = switch (expectedCode) {
            case "INSUFFICIENT_CAPACITY" -> INSUFFICIENT_BOOKING_ID;
            case "IDEMPOTENCY_CONFLICT" -> CONFLICT_BOOKING_ID;
            default -> ALREADY_RELEASED_RESERVE_BOOKING_ID;
        };

        var request = new CreateBookingRequest(
                CONFLICT_EVENT_ID,
                List.of(
                        new CreateBookingRequest.Line(TIER_ID, 2)
                )
        );

        var error = assertThrows(
                BookingCreationRules.Violation.class,
                () -> bookingCapacity.reserve(bookingId, request)
        );

        assertEquals(expectedCode, error.code());
    }

    // ==========================================
    // TEST 6 : Liberation avec authentification
    // ==========================================

    @Test
    void libereLesPlacesAvecLesIdentifiantsDeLaRetenue() {

        assertDoesNotThrow(
                () -> bookingCapacity.release(EVENT_ID, BOOKING_ID)
        );
    }

    // ==========================================
    // TEST 7 : Recuperation et reutilisation du token
    // ==========================================

    @Test
    void reutiliseLeTokenM2MTantQuIlEstValide() {

        var request = new EventCapacityClient.CapacityRequest(
                BOOKING_ID,
                List.of(
                        new EventCapacityClient.CapacityLine(TIER_ID, 2)
                )
        );

        var reservation = capacityClient.reserve(EVENT_ID, request);

        assertEquals("RESERVED", reservation.status());

        int tokenRequestsAfterReservation = TOKEN_REQUESTS.get();

        assertTrue(tokenRequestsAfterReservation > 0);

        var release = capacityClient.release(EVENT_ID, BOOKING_ID);

        assertEquals(200, release.getStatusCode().value());
        assertNotNull(release.getBody());
        assertEquals("RELEASED", release.getBody().status());

        assertEquals(
                tokenRequestsAfterReservation,
                TOKEN_REQUESTS.get(),
                "Le token valide doit etre reutilise"
        );
    }

    @Test
    void renouvelleLeTokenM2MApresExpiration() {

        var request = new EventCapacityClient.CapacityRequest(
                BOOKING_ID,
                List.of(
                        new EventCapacityClient.CapacityLine(TIER_ID, 2)
                )
        );

        // Recuperer un premier token
        capacityClient.reserve(EVENT_ID, request);

        var currentClient =
                authorizedClientService.loadAuthorizedClient(
                        "booking-m2m",
                        "booking-service"
                );

        assertNotNull(currentClient);

        // Simuler un token expire
        var expiredToken = new OAuth2AccessToken(
                OAuth2AccessToken.TokenType.BEARER,
                "expired-test-token",
                Instant.now().minusSeconds(3600),
                Instant.now().minusSeconds(60)
        );

        var expiredClient = new OAuth2AuthorizedClient(
                currentClient.getClientRegistration(),
                "booking-service",
                expiredToken
        );

        var principal =
                new UsernamePasswordAuthenticationToken(
                        "booking-service",
                        null,
                        List.of()
                );

        authorizedClientService.saveAuthorizedClient(
                expiredClient,
                principal
        );

        int requestsBeforeRenewal = TOKEN_REQUESTS.get();

        // Feign doit recuperer automatiquement un nouveau token
        var response = capacityClient.release(
                EVENT_ID,
                BOOKING_ID
        );

        assertEquals(200, response.getStatusCode().value());
        assertNotNull(response.getBody());
        assertEquals("RELEASED", response.getBody().status());

        assertEquals(
                requestsBeforeRenewal + 1,
                TOKEN_REQUESTS.get(),
                "Un token expire doit etre renouvele"
        );

        var renewedClient =
                authorizedClientService.loadAuthorizedClient(
                        "booking-m2m",
                        "booking-service"
                );

        assertNotNull(renewedClient);

        assertEquals(
                TEST_ACCESS_TOKEN,
                renewedClient.getAccessToken().getTokenValue()
        );

        assertTrue(
                renewedClient.getAccessToken()
                        .getExpiresAt()
                        .isAfter(Instant.now())
        );
    }
    @Test
    void bloqueLesAppelsEventQuandKeycloakEstIndisponible() {

        authorizedClientService.removeAuthorizedClient(
                "booking-m2m",
                "booking-service"
        );

        int requestsBefore = CAPACITY_REQUESTS.get();

        KEYCLOAK_AVAILABLE.set(false);

        try {
            var request = new EventCapacityClient.CapacityRequest(
                    BOOKING_ID,
                    List.of(
                            new EventCapacityClient.CapacityLine(
                                    TIER_ID, 2
                            )
                    )
            );

            assertThrows(
                    ClientAuthorizationException.class,
                    () -> capacityClient.reserve(EVENT_ID, request)
            );

            assertThrows(
                    ClientAuthorizationException.class,
                    () -> capacityClient.release(EVENT_ID, BOOKING_ID)
            );

            assertEquals(
                    requestsBefore,
                    CAPACITY_REQUESTS.get(),
                    "Aucun appel interne ne doit atteindre Event "
                            + "sans authentification valide"
            );

        } finally {
            KEYCLOAK_AVAILABLE.set(true);
        }
    }

    @Test
    void accepteUneLiberationConfirmeeParUn204SansCorps() {
        assertDoesNotThrow(
                () -> bookingCapacity.release(EVENT_ID, NO_CONTENT_BOOKING_ID)
        );
    }

    @Test
    void refuseUneLiberation200SansCorps() {
        var error = assertThrows(
                BookingCreationRules.Violation.class,
                () -> bookingCapacity.release(EVENT_ID, EMPTY_BODY_BOOKING_ID)
        );

        assertEquals("DEPENDENCY_UNAVAILABLE", error.code());
    }

    @Test
    void laisseEnAttenteUneLiberationRefuseePar409() {
        var error = assertThrows(
                BookingCreationRules.Violation.class,
                () -> bookingCapacity.release(EVENT_ID, ALREADY_RELEASED_BOOKING_ID)
        );

        assertEquals("DEPENDENCY_UNAVAILABLE", error.code());
    }

    @Test
    void laisseLaLiberationEnAttenteQuandLaRetenueEstIntrouvable() {
        var error = assertThrows(
                BookingCreationRules.Violation.class,
                () -> bookingCapacity.release(EVENT_ID, MISSING_BOOKING_ID)
        );

        assertEquals("DEPENDENCY_UNAVAILABLE", error.code());
    }

    @Test
    void neMasquePasLesAutresErreurs404() {
        var error = assertThrows(BookingCreationRules.Violation.class,
                () -> bookingCapacity.release(EVENT_ID, UNKNOWN_BOOKING_ID));
        assertEquals("DEPENDENCY_UNAVAILABLE", error.code());
    }

    @Test
    void refuseUneReponse404Invalide() {
        var error = assertThrows(BookingCreationRules.Violation.class,
                () -> bookingCapacity.release(EVENT_ID, INVALID_RESPONSE_BOOKING_ID));
        assertEquals("DEPENDENCY_UNAVAILABLE", error.code());
    }
}
