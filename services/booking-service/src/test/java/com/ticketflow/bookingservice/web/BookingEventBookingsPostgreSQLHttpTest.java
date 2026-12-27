package com.ticketflow.bookingservice.web;

import com.ticketflow.bookingservice.persistence.Booking;
import com.ticketflow.bookingservice.persistence.BookingRepository;
import com.ticketflow.bookingservice.service.BookingPricing;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BookingEventBookingsPostgreSQLHttpTest {

    private static final String TOKEN = "notification-postgresql-test-token";
    private static final int PAGE_SIZE = 50;
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:17");

    @DynamicPropertySource
    static void configurePostgreSQL(DynamicPropertyRegistry registry) {
        POSTGRES.start();

        org.flywaydb.core.Flyway.configure()
                .dataSource(
                        POSTGRES.getJdbcUrl(),
                        POSTGRES.getUsername(),
                        POSTGRES.getPassword()
                )
                .locations("classpath:db/migration")
                .load()
                .migrate();

        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");
    }

    @AfterAll
    static void stopPostgreSQL() {
        POSTGRES.stop();
    }

    @LocalServerPort
    private int port;

    @Autowired
    private BookingRepository repository;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @ParameterizedTest
    @ValueSource(ints = {50, 100, 150})
    void returnsEveryConfirmedBookingOnceAcrossExactPageBoundaries(int count)
            throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        UUID ticketTierId = UUID.randomUUID();
        Instant createdAt = Instant.now();
        Set<UUID> expectedBookingIds = new HashSet<>();
        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(
                        ticketTierId, 1, new BigDecimal("150.00"))),
                new BigDecimal("150.00"),
                "MAD"
        );

        for (int index = 0; index < count; index++) {
            UUID bookingId = UUID.randomUUID();
            repository.saveAndFlush(new Booking(
                    bookingId,
                    customerId,
                    eventId,
                    "pagination-" + bookingId,
                    quote,
                    createdAt.plusNanos(index),
                    createdAt.plusSeconds(900)
            ));
            assertThat(repository.confirmIfPendingAndNotExpired(
                    bookingId, "payment-" + bookingId, createdAt)).isEqualTo(1);
            expectedBookingIds.add(bookingId);
        }

        when(jwtDecoder.decode(TOKEN)).thenReturn(notificationClientJwt());
        var actualBookingIds = new ArrayList<UUID>();
        int totalPages = count / PAGE_SIZE;

        try (var client = HttpClient.newHttpClient()) {
            for (int page = 0; page < totalPages; page++) {
                var request = HttpRequest.newBuilder(URI.create(
                                "http://localhost:" + port
                                        + "/api/v1/internal/events/" + eventId
                                        + "/bookings?status=CONFIRMED&page=" + page
                                        + "&size=" + PAGE_SIZE))
                        .header("Authorization", "Bearer " + TOKEN)
                        .GET()
                        .build();
                var response = client.send(request, HttpResponse.BodyHandlers.ofString());

                assertThat(response.statusCode()).isEqualTo(200);
                var body = objectMapper.readTree(response.body());
                assertThat(body.path("page").asInt()).isEqualTo(page);
                assertThat(body.path("size").asInt()).isEqualTo(PAGE_SIZE);
                assertThat(body.path("totalElements").asLong()).isEqualTo(count);
                assertThat(body.path("totalPages").asInt()).isEqualTo(totalPages);
                assertThat(body.path("content").size()).isEqualTo(PAGE_SIZE);

                body.path("content").forEach(booking ->
                        actualBookingIds.add(UUID.fromString(
                                booking.path("bookingId").asString())));
            }
        }

        assertThat(actualBookingIds).hasSize(count);
        assertThat(new HashSet<>(actualBookingIds)).hasSize(count)
                .containsExactlyInAnyOrderElementsOf(expectedBookingIds);
    }

    private static Jwt notificationClientJwt() {
        return Jwt.withTokenValue(TOKEN)
                .header("alg", "none")
                .claim("sub", "service-account-notification-service-m2m")
                .claim("azp", "notification-service-m2m")
                .claim("aud", List.of("booking-service"))
                .claim("realm_access", Map.of(
                        "roles", List.of("booking:notification:read")))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
    }
}
