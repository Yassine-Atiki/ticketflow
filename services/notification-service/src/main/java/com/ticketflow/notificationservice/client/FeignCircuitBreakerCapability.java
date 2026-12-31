package com.ticketflow.notificationservice.client;

import feign.Capability;
import feign.Client;
import feign.Response;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(
        name = "ticketflow.feign.circuit-breaker.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public final class FeignCircuitBreakerCapability implements Capability {

    private final CircuitBreakerRegistry registry;

    public FeignCircuitBreakerCapability(
            @Value("${ticketflow.feign.circuit-breaker.window-size:10}")
            int windowSize,
            @Value("${ticketflow.feign.circuit-breaker.failure-threshold:50}")
            float failureThreshold,
            @Value("${ticketflow.feign.circuit-breaker.wait-seconds:10}")
            long waitSeconds
    ) {
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .slidingWindowSize(windowSize)
                .minimumNumberOfCalls(windowSize)
                .failureRateThreshold(failureThreshold)
                .waitDurationInOpenState(Duration.ofSeconds(waitSeconds))
                .build();

        this.registry = CircuitBreakerRegistry.of(config);
    }

    @Override
    public Client enrich(Client delegate) {
        return (request, options) -> {
            URI uri = URI.create(request.url());

            String destination = uri.getScheme() + "://"
                    + uri.getHost() + ":" + uri.getPort();

            CircuitBreaker breaker = registry.circuitBreaker(destination);

            if (!breaker.tryAcquirePermission()) {
                throw new IOException("Dependency circuit breaker is open.");
            }

            long start = System.nanoTime();

            Response response;

            try {
                response = delegate.execute(request, options);
            } catch (IOException | RuntimeException | Error failure) {
                breaker.onError(
                        System.nanoTime() - start,
                        TimeUnit.NANOSECONDS,
                        failure
                );
                throw failure;
            }

            if (response.status() >= 500 || response.status() == 429) {
                breaker.onError(
                        System.nanoTime() - start,
                        TimeUnit.NANOSECONDS,
                        new IOException("Dependency unavailable.")
                );
            } else {
                breaker.onSuccess(
                        System.nanoTime() - start,
                        TimeUnit.NANOSECONDS
                );
            }

            return response;
        };
    }
}
