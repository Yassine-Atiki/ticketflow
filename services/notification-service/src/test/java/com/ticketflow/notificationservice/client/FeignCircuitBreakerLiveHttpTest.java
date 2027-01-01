package com.ticketflow.notificationservice.client;

import com.sun.net.httpserver.HttpServer;
import feign.Response;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.cloud.openfeign.FeignAutoConfiguration;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.web.bind.annotation.GetMapping;

import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@SpringJUnitConfig(FeignCircuitBreakerLiveHttpTest.Config.class)
@TestPropertySource(properties = {
    "ticketflow.feign.circuit-breaker.enabled=true",
    "ticketflow.feign.circuit-breaker.window-size=10",
    "ticketflow.feign.circuit-breaker.failure-threshold=50",
    "ticketflow.feign.circuit-breaker.wait-seconds=10"
})
class FeignCircuitBreakerLiveHttpTest {

    private static final AtomicInteger requests = new AtomicInteger();
    private static final AtomicInteger status = new AtomicInteger(503);
    private static HttpServer server;

    @Configuration(proxyBeanMethods = false)
    @EnableFeignClients(clients = ProbeClient.class)
    @Import({
        FeignAutoConfiguration.class,
        FeignCircuitBreakerCapability.class
    })
    static class Config {
    }

    @FeignClient(name = "resilience-probe", url = "${probe.url}")
    public interface ProbeClient {
        @GetMapping("/probe")
        Response probe();
    }

    @Autowired
    private ProbeClient client;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        try {
            server = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0), 0
            );

            server.createContext("/probe", exchange -> {
                requests.incrementAndGet();
                exchange.sendResponseHeaders(status.get(), -1);
                exchange.close();
            });

            server.start();

            registry.add("probe.url", () ->
                "http://127.0.0.1:" + server.getAddress().getPort()
            );
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    @AfterAll
    static void cleanup() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void opensAndRecoversAgainstRealHttpServer() throws Exception {

        for (int i = 0; i < 10; i++) {
            try (Response response = client.probe()) {
                assertEquals(503, response.status());
            }
        }

        assertEquals(10, requests.get());

        assertThrows(RuntimeException.class, () -> {
            try (Response response = client.probe()) {
                // Open circuit must prevent this HTTP call.
            }
        });

        assertEquals(10, requests.get());

        System.out.println("OPEN: HTTP request blocked.");

        status.set(200);

        Thread.sleep(11000);

        for (int i = 0; i < 11; i++) {
            try (Response response = client.probe()) {
                assertEquals(200, response.status());
            }
        }

        assertEquals(21, requests.get());

        System.out.println("RECOVERY: HTTP requests successful.");
    }
}