package com.ticketflow.notificationservice.client;

import feign.Client;
import feign.Feign;
import feign.FeignException;
import feign.Request;
import feign.RequestLine;
import feign.Response;
import feign.RetryableException;
import feign.Retryer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class FeignCircuitBreakerCapabilityTest {

    public interface Probe {

        @RequestLine("GET /probe")
        String get();
    }

    private Probe probe(
            Client delegate,
            FeignCircuitBreakerCapability capability,
            String url
    ) {
        return Feign.builder()
                .client(delegate)
                .retryer(Retryer.NEVER_RETRY)
                .addCapability(capability)
                .target(Probe.class, url);
    }

    private Response response(Request request, int status) {
        return Response.builder()
                .request(request)
                .status(status)
                .reason("Test response")
                .headers(Map.of())
                .body("test", StandardCharsets.UTF_8)
                .build();
    }

    @Test
    void returnsSuccessfulResponse() throws Exception {
        Client delegate = mock(Client.class);

        when(delegate.execute(any(), any())).thenAnswer(invocation ->
                response(invocation.getArgument(0), 200));

        var capability = new FeignCircuitBreakerCapability(2, 50, 60);
        Probe client = probe(delegate, capability, "http://event-service");

        assertEquals("test", client.get());
    }

    @Test
    void opensCircuitAfterServerFailures() throws Exception {
        Client delegate = mock(Client.class);

        when(delegate.execute(any(), any())).thenAnswer(invocation ->
                response(invocation.getArgument(0), 503));

        var capability = new FeignCircuitBreakerCapability(2, 50, 60);
        Probe client = probe(delegate, capability, "http://event-service");

        assertEquals(503,
                assertThrows(FeignException.class, client::get).status());

        assertEquals(503,
                assertThrows(FeignException.class, client::get).status());

        assertThrows(RetryableException.class, client::get);

        verify(delegate, times(2)).execute(any(), any());
    }

    @Test
    void preservesBusinessErrorsWithoutOpeningCircuit() throws Exception {
        Client delegate = mock(Client.class);
        AtomicInteger calls = new AtomicInteger();

        when(delegate.execute(any(), any())).thenAnswer(invocation ->
                response(invocation.getArgument(0),
                        calls.incrementAndGet() % 2 == 1 ? 404 : 409));

        var capability = new FeignCircuitBreakerCapability(2, 50, 60);
        Probe client = probe(delegate, capability, "http://event-service");

        for (int i = 0; i < 4; i++) {
            int expected = i % 2 == 0 ? 404 : 409;

            assertEquals(expected,
                    assertThrows(FeignException.class, client::get).status());
        }

        verify(delegate, times(4)).execute(any(), any());
    }

    @Test
    void opensCircuitAfterConnectionFailures() throws Exception {
        Client delegate = mock(Client.class);

        when(delegate.execute(any(), any()))
                .thenThrow(new IOException("Unavailable"));

        var capability = new FeignCircuitBreakerCapability(2, 50, 60);
        Probe client = probe(delegate, capability, "http://event-service");

        assertThrows(RetryableException.class, client::get);
        assertThrows(RetryableException.class, client::get);
        assertThrows(RetryableException.class, client::get);

        verify(delegate, times(2)).execute(any(), any());
    }

    @Test
    void isolatesDifferentDependencies() throws Exception {
        Client delegate = mock(Client.class);

        when(delegate.execute(any(), any())).thenAnswer(invocation ->
                response(invocation.getArgument(0), 503));

        var capability = new FeignCircuitBreakerCapability(2, 50, 60);

        Probe event = probe(delegate, capability, "http://event-service");
        Probe customer = probe(delegate, capability, "http://customer-service");

        assertThrows(FeignException.class, event::get);
        assertThrows(FeignException.class, event::get);
        assertThrows(RetryableException.class, event::get);

        assertEquals(503,
                assertThrows(FeignException.class, customer::get).status());

        verify(delegate, times(3)).execute(any(), any());
    }
}
