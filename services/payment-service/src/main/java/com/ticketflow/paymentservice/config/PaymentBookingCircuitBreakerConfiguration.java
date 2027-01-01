package com.ticketflow.paymentservice.config;

import com.ticketflow.paymentservice.exceptions.BookingNotFoundException;
import io.github.resilience4j.common.circuitbreaker.configuration.CircuitBreakerConfigCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Unknown bookings are business misses. They must not open the Booking circuit.
 * Timeouts, connection failures and 5xx responses stay recorded as failures.
 *
 * Config Server owns the window and thresholds. Payment owns the Java ignore
 * rule. The registrar applies that rule after the registry exists, including
 * the Feign circuit resolved for BookingClient#getBooking.
 */
@Configuration
public class PaymentBookingCircuitBreakerConfiguration {

    static final String BOOKING_LOOKUP_CIRCUIT = "booking-service";

    @Bean
    CircuitBreakerConfigCustomizer bookingServiceCircuitBreakerCustomizer() {
        return ignoreBusinessMisses(BOOKING_LOOKUP_CIRCUIT);
    }

    @Bean
    CircuitBreakerConfigCustomizer defaultBookingCircuitBreakerCustomizer() {
        return ignoreBusinessMisses("default");
    }

    private static CircuitBreakerConfigCustomizer ignoreBusinessMisses(String name) {
        return CircuitBreakerConfigCustomizer.of(
                name,
                builder -> builder.ignoreException(PaymentBookingCircuitBreakerConfiguration::isBusinessMiss));
    }

    static boolean isBusinessMiss(Throwable throwable) {
        for (Throwable current = throwable; current != null; current = current.getCause()) {
            if (current instanceof BookingNotFoundException) {
                return true;
            }
        }
        return false;
    }
}
