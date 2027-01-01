package com.ticketflow.paymentservice.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import com.ticketflow.paymentservice.exceptions.BookingNotFoundException;
import com.ticketflow.paymentservice.exceptions.BookingUnavailableException;
import com.ticketflow.paymentservice.service.BookingLookupService;
import feign.Target;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import org.springframework.cloud.openfeign.CircuitBreakerNameResolver;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
class BookingFeignCircuitBreakerIntegrationTest {

    private enum StubMode {
        NOT_FOUND,
        SERVER_ERROR,
        OK
    }

    private static final UUID CUSTOMER_ID = UUID.fromString("aaaaaaaa-5717-4562-b3fc-2c963f66afa6");
    private static final AtomicInteger hits = new AtomicInteger();
    private static final AtomicReference<StubMode> mode = new AtomicReference<>(StubMode.NOT_FOUND);
    private static final AtomicReference<UUID> payableId = new AtomicReference<>();
    private static HttpServer server;

    @MockitoBean
    JwtDecoder jwtDecoder;

    @Autowired
    BookingClient bookingClient;

    @Autowired
    BookingLookupService bookings;

    @Autowired
    CircuitBreakerRegistry circuitBreakers;

    @Autowired
    CircuitBreakerNameResolver circuitBreakerNameResolver;

    @DynamicPropertySource
    static void bookingStub(DynamicPropertyRegistry registry) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/internal/bookings/", exchange -> {
            hits.incrementAndGet();
            String path = exchange.getRequestURI().getPath();
            UUID requested = UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
            StubMode current = mode.get();
            if (current == StubMode.OK && requested.equals(payableId.get())) {
                byte[] body = snapshotJson(requested).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            } else if (current == StubMode.SERVER_ERROR) {
                exchange.sendResponseHeaders(503, -1);
            } else {
                byte[] body = "{\"code\":\"BOOKING_NOT_FOUND\"}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(404, body.length);
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.start();
        registry.add("payment.booking.base-url",
                () -> "http://127.0.0.1:" + server.getAddress().getPort());
        registry.add("spring.cloud.openfeign.circuitbreaker.enabled", () -> "true");
    }

    @AfterAll
    static void stopStub() {
        if (server != null) {
            server.stop(0);
        }
    }

    @BeforeEach
    void resetCircuits() {
        hits.set(0);
        mode.set(StubMode.NOT_FOUND);
        payableId.set(null);
        circuitBreakers.getAllCircuitBreakers().forEach(CircuitBreaker::reset);
    }

    @Test
    void bookingNotFoundResponsesAreIgnoredByTheFeignCircuit() throws Exception {
        CircuitBreaker feignCircuit = feignCircuit();
        CircuitBreaker lookupCircuit = circuitBreakers.circuitBreaker("booking-service");
        int calls = callsNeededToExceedThreshold(feignCircuit.getCircuitBreakerConfig());

        assertThat(feignCircuit.getName()).isEqualTo(resolvedFeignCircuitName());
        assertThat(feignCircuit.getCircuitBreakerConfig()
                .getIgnoreExceptionPredicate()
                .test(new BookingNotFoundException(UUID.randomUUID()))).isTrue();

        for (int i = 0; i < calls; i++) {
            UUID missingId = UUID.randomUUID();
            assertThatThrownBy(() -> bookings.requireBooking(missingId))
                    .isInstanceOf(BookingNotFoundException.class);
        }

        assertThat(hits.get()).isEqualTo(calls);
        assertThat(feignCircuit.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(feignCircuit.getMetrics().getNumberOfFailedCalls()).isZero();
        assertThat(lookupCircuit.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(lookupCircuit.getMetrics().getNumberOfFailedCalls()).isZero();

        UUID existingId = UUID.randomUUID();
        payableId.set(existingId);
        mode.set(StubMode.OK);

        BookingSnapshot snapshot = bookings.requireBooking(existingId);

        assertThat(snapshot.id()).isEqualTo(existingId);
        assertThat(snapshot.customerId()).isEqualTo(CUSTOMER_ID);
        assertThat(feignCircuit.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(lookupCircuit.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(hits.get()).isEqualTo(calls + 1);
    }

    @Test
    void bookingServerErrorsOpenTheFeignCircuitAtTheConfiguredThreshold() throws Exception {
        CircuitBreaker feignCircuit = feignCircuit();
        CircuitBreakerConfig config = feignCircuit.getCircuitBreakerConfig();
        int calls = callsNeededToExceedThreshold(config);
        mode.set(StubMode.SERVER_ERROR);

        assertThat(config.getIgnoreExceptionPredicate()
                .test(new BookingUnavailableException())).isFalse();

        for (int i = 0; i < calls; i++) {
            UUID bookingId = UUID.randomUUID();
            assertThatThrownBy(() -> bookingClient.getBooking(bookingId))
                    .isInstanceOf(RuntimeException.class);
            if (feignCircuit.getState() == CircuitBreaker.State.OPEN) {
                break;
            }
        }

        assertThat(feignCircuit.getMetrics().getNumberOfFailedCalls())
                .isGreaterThanOrEqualTo(config.getMinimumNumberOfCalls());
        assertThat(feignCircuit.getMetrics().getFailureRate())
                .isGreaterThanOrEqualTo(config.getFailureRateThreshold());
        assertThat(feignCircuit.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        int hitsWhenOpen = hits.get();
        UUID blockedId = UUID.randomUUID();
        assertThatThrownBy(() -> bookingClient.getBooking(blockedId))
                .isInstanceOf(NoFallbackAvailableException.class)
                .hasCauseInstanceOf(CallNotPermittedException.class);
        assertThatThrownBy(() -> bookings.requireBooking(blockedId))
                .isInstanceOf(BookingUnavailableException.class);
        assertThat(hits.get()).isEqualTo(hitsWhenOpen);
        assertThat(feignCircuit.getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    private CircuitBreaker feignCircuit() throws Exception {
        return circuitBreakers.circuitBreaker(resolvedFeignCircuitName());
    }

    private String resolvedFeignCircuitName() throws Exception {
        return circuitBreakerNameResolver.resolveCircuitBreakerName(
                "booking-service",
                new Target.HardCodedTarget<>(BookingClient.class, "booking-service", "http://booking-service"),
                BookingClient.class.getMethod("getBooking", UUID.class));
    }

    private static int callsNeededToExceedThreshold(CircuitBreakerConfig config) {
        return Math.max(config.getSlidingWindowSize(), config.getMinimumNumberOfCalls());
    }

    private static String snapshotJson(UUID bookingId) {
        return """
                {"id":"%s","customerId":"%s","status":"PENDING_PAYMENT","totalAmount":%s,"currency":"EUR","expiresAt":"%s"}
                """.formatted(bookingId, CUSTOMER_ID, new BigDecimal("80.00"), Instant.parse("2027-01-01T18:00:00Z"));
    }
}
