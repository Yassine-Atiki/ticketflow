package com.ticketflow.paymentservice.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketflow.paymentservice.exceptions.BookingNotFoundException;
import com.ticketflow.paymentservice.exceptions.BookingUnavailableException;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PaymentBookingCircuitBreakerConfigurationTest {

    @Test
    void unknownBookingIsABusinessMiss() {
        assertThat(PaymentBookingCircuitBreakerConfiguration.isBusinessMiss(
                new BookingNotFoundException(UUID.randomUUID()))).isTrue();
        assertThat(PaymentBookingCircuitBreakerConfiguration.isBusinessMiss(
                new RuntimeException("wrapped", new BookingNotFoundException(UUID.randomUUID())))).isTrue();
    }

    @Test
    void technicalBookingFailureIsNotIgnored() {
        assertThat(PaymentBookingCircuitBreakerConfiguration.isBusinessMiss(
                new BookingUnavailableException())).isFalse();
        assertThat(PaymentBookingCircuitBreakerConfiguration.isBusinessMiss(
                new IllegalStateException("timeout"))).isFalse();
    }
}
