package com.ticketflow.paymentservice.config;

import com.ticketflow.paymentservice.client.BookingClient;
import feign.Feign;
import feign.Target;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.lang.reflect.Method;
import java.util.UUID;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.openfeign.CircuitBreakerNameResolver;
import org.springframework.stereotype.Component;

/**
 * Applies the Booking business-miss ignore rule after the circuit registry is
 * created. Feign circuits are otherwise built from the default config.
 * OpenFeign names the Booking lookup circuit with its CircuitBreakerNameResolver,
 * which strips non-alphanumeric characters unless alphanumeric ids are disabled.
 */
@Component
public class PaymentBookingCircuitBreakerRegistrar implements InitializingBean {

    private final CircuitBreakerRegistry circuitBreakers;
    private final ObjectProvider<CircuitBreakerNameResolver> nameResolvers;
    private final boolean alphanumericIds;

    public PaymentBookingCircuitBreakerRegistrar(
            CircuitBreakerRegistry circuitBreakers,
            ObjectProvider<CircuitBreakerNameResolver> nameResolvers,
            @Value("${spring.cloud.openfeign.circuitbreaker.alphanumeric-ids.enabled:true}")
            boolean alphanumericIds) {
        this.circuitBreakers = circuitBreakers;
        this.nameResolvers = nameResolvers;
        this.alphanumericIds = alphanumericIds;
    }

    @Override
    public void afterPropertiesSet() throws Exception {
        applyIgnore(PaymentBookingCircuitBreakerConfiguration.BOOKING_LOOKUP_CIRCUIT);
        applyIgnore(feignBookingLookupCircuit());
    }

    String feignBookingLookupCircuit() throws Exception {
        Method method = BookingClient.class.getMethod("getBooking", UUID.class);
        CircuitBreakerNameResolver resolver = nameResolvers.getIfAvailable();
        if (resolver != null) {
            return resolver.resolveCircuitBreakerName(
                    "booking-service",
                    new Target.HardCodedTarget<>(BookingClient.class, "booking-service", "http://booking-service"),
                    method);
        }
        String configKey = Feign.configKey(BookingClient.class, method);
        return alphanumericIds ? configKey.replaceAll("[^a-zA-Z0-9]", "") : configKey;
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
