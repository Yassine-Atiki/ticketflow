package com.ticketflow.paymentservice.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.ticketflow.paymentservice.client.BookingClient;
import com.ticketflow.paymentservice.exceptions.BookingNotFoundException;
import com.ticketflow.paymentservice.exceptions.BookingUnavailableException;
import feign.Feign;
import feign.FeignException;
import feign.Request;
import feign.Response;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
class BookingLookupCircuitBreakerTest {

    @MockitoBean
    JwtDecoder jwtDecoder;

    @MockitoBean
    BookingClient bookingClient;

    @Autowired
    BookingLookupService bookings;

    @Autowired
    CircuitBreakerRegistry circuitBreakers;

    private final UUID customerId = UUID.fromString("aaaaaaaa-5717-4562-b3fc-2c963f66afa6");

    @Test
    void unknownBookingDoesNotOpenTheCircuit() throws Exception {
        CircuitBreaker circuitBreaker = circuitBreakers.circuitBreaker("booking-service");
        circuitBreaker.reset();
        UUID bookingId = UUID.randomUUID();
        when(bookingClient.getBooking(bookingId)).thenThrow(bookingError(bookingId, 404));

        for (int i = 0; i < 12; i++) {
            assertThatThrownBy(() -> bookings.requireOwnedBooking(bookingId, customerId, false))
                    .isInstanceOf(BookingNotFoundException.class);
            assertThatThrownBy(() -> bookings.requireBooking(bookingId))
                    .isInstanceOf(BookingNotFoundException.class);
        }

        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(circuitBreaker.getMetrics().getNumberOfFailedCalls()).isZero();
        assertThat(circuitBreaker.getCircuitBreakerConfig()
                .getIgnoreExceptionPredicate()
                .test(new BookingNotFoundException(bookingId))).isTrue();
        String feignCircuit = Feign.configKey(
                BookingClient.class, BookingClient.class.getMethod("getBooking", UUID.class))
                .replaceAll("[^a-zA-Z0-9]", "");
        assertThat(circuitBreakers.circuitBreaker(feignCircuit).getCircuitBreakerConfig()
                .getIgnoreExceptionPredicate()
                .test(new BookingNotFoundException(bookingId))).isTrue();
        assertThat(circuitBreakers.circuitBreaker(feignCircuit).getState())
                .isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void technicalBookingFailureIsRecordedByTheCircuit() {
        CircuitBreaker circuitBreaker = circuitBreakers.circuitBreaker("booking-service");
        circuitBreaker.reset();
        UUID bookingId = UUID.randomUUID();
        when(bookingClient.getBooking(bookingId)).thenThrow(bookingError(bookingId, 503));

        assertThatThrownBy(() -> bookings.requireOwnedBooking(bookingId, customerId, false))
                .isInstanceOf(BookingUnavailableException.class);

        assertThat(circuitBreaker.getMetrics().getNumberOfFailedCalls()).isGreaterThanOrEqualTo(1);
        assertThat(circuitBreaker.getCircuitBreakerConfig()
                .getIgnoreExceptionPredicate()
                .test(new BookingUnavailableException())).isFalse();
    }

    private static FeignException bookingError(UUID bookingId, int status) {
        return FeignException.errorStatus(
                "getBooking",
                Response.builder()
                        .status(status)
                        .reason("booking")
                        .request(Request.create(
                                Request.HttpMethod.GET,
                                "/api/v1/internal/bookings/" + bookingId,
                                Map.of(),
                                null,
                                StandardCharsets.UTF_8,
                                null))
                        .build());
    }
}
