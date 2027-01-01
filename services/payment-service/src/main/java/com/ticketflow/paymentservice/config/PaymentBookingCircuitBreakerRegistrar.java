package com.ticketflow.paymentservice.config;

import com.ticketflow.paymentservice.client.BookingClient;
import feign.Feign;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.util.UUID;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

/**
 * Applies the Booking business-miss ignore rule after the circuit registry is
 * created. Feign circuits are otherwise built from the default config.
 */
@Component
public class PaymentBookingCircuitBreakerRegistrar implements InitializingBean {

    private final CircuitBreakerRegistry circuitBreakers;

    public PaymentBookingCircuitBreakerRegistrar(CircuitBreakerRegistry circuitBreakers) {
        this.circuitBreakers = circuitBreakers;
    }

    @Override
    public void afterPropertiesSet() throws Exception {
        applyIgnore(PaymentBookingCircuitBreakerConfiguration.BOOKING_LOOKUP_CIRCUIT);
        applyIgnore(Feign.configKey(
                BookingClient.class,
                BookingClient.class.getMethod("getBooking", UUID.class)));
    }

    private void applyIgnore(String name) {
        CircuitBreakerConfig config = CircuitBreakerConfig.from(currentConfig(name))
                .ignoreException(PaymentBookingCircuitBreakerConfiguration::isBusinessMiss)
                .build();
        circuitBreakers.addConfiguration(name, config);
        circuitBreakers.remove(name);
        circuitBreakers.circuitBreaker(name, config);
    }

    private CircuitBreakerConfig currentConfig(String name) {
        return circuitBreakers.find(name)
                .map(CircuitBreaker::getCircuitBreakerConfig)
                .or(() -> circuitBreakers.getConfiguration(name))
                .orElseGet(circuitBreakers::getDefaultConfig);
    }
}
