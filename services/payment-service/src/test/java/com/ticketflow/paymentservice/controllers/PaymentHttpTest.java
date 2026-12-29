package com.ticketflow.paymentservice.controllers;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketflow.paymentservice.client.BookingClient;
import com.ticketflow.paymentservice.client.BookingSnapshot;
import com.ticketflow.paymentservice.repos.PaymentOutboxRepo;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
class PaymentHttpTest {

    @Autowired
    WebApplicationContext context;

    @Autowired
    PaymentOutboxRepo outboxRepo;

    @MockitoBean
    JwtDecoder jwtDecoder;

    @MockitoBean
    BookingClient bookingClient;

    MockMvc mockMvc;

    private final UUID customerId = UUID.fromString("aaaaaaaa-5717-4562-b3fc-2c963f66afa6");

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void htmlFormIsNotServed() throws Exception {
        mockMvc.perform(get("/payments"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void apiRejectsMissingToken() throws Exception {
        mockMvc.perform(post("/api/payments")
                        .header("Idempotency-Key", "no-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(UUID.randomUUID())))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void apiCreatesThenReadsSimulatesAndReplays() throws Exception {
        UUID bookingId = UUID.randomUUID();
        when(bookingClient.getBooking(bookingId)).thenReturn(payable(bookingId, "80.00", "EUR"));

        String location = mockMvc.perform(post("/api/payments")
                        .with(customer())
                        .header("Idempotency-Key", "pay-" + bookingId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(bookingId)))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.amount").value(80.00))
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.provider").value("SIMULATED"))
                .andReturn().getResponse().getHeader("Location");

        mockMvc.perform(get(URI.create(location)).with(customer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bookingId").value(bookingId.toString()));

        mockMvc.perform(post("/api/payments")
                        .with(customer())
                        .header("Idempotency-Key", "pay-" + bookingId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(bookingId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").exists());

        mockMvc.perform(get("/api/payments/booking/" + bookingId).with(customer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        String paymentId = paymentId(location);
        mockMvc.perform(post("/api/payments/" + paymentId + "/simulate")
                        .with(customer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"SUCCEEDED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
    }

    @Test
    void apiRejectsSimulationWhenTheBookingIsNoLongerPayable() throws Exception {
        UUID bookingId = UUID.randomUUID();
        when(bookingClient.getBooking(bookingId)).thenReturn(payable(bookingId, "40.00", "MAD"));
        String paymentId = createPayment(bookingId, "late-" + bookingId);
        when(bookingClient.getBooking(bookingId)).thenReturn(new BookingSnapshot(
                bookingId, customerId, "EXPIRED", new BigDecimal("40.00"), "MAD", Instant.now().minusSeconds(5)));

        mockMvc.perform(post("/api/payments/" + paymentId + "/simulate")
                        .with(customer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"SUCCEEDED\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void apiAllowsARetryAfterAFailedPayment() throws Exception {
        UUID bookingId = UUID.randomUUID();
        when(bookingClient.getBooking(bookingId)).thenReturn(payable(bookingId, "15.00", "MAD"));
        String paymentId = createPayment(bookingId, "fail-" + bookingId);

        mockMvc.perform(post("/api/payments/" + paymentId + "/simulate")
                        .with(customer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"FAILED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"));

        mockMvc.perform(post("/api/payments")
                        .with(customer())
                        .header("Idempotency-Key", "retry-" + bookingId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(bookingId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void apiRejectsASecondPaymentForTheSameBooking() throws Exception {
        UUID bookingId = UUID.randomUUID();
        when(bookingClient.getBooking(bookingId)).thenReturn(payable(bookingId, "10.00", "MAD"));

        mockMvc.perform(post("/api/payments")
                        .with(customer())
                        .header("Idempotency-Key", "first-" + bookingId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(bookingId)))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/payments")
                        .with(customer())
                        .header("Idempotency-Key", "second-" + bookingId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(bookingId)))
                .andExpect(status().isConflict());
    }

    @Test
    void apiCancelsAPendingPayment() throws Exception {
        UUID bookingId = UUID.randomUUID();
        when(bookingClient.getBooking(bookingId)).thenReturn(payable(bookingId, "25.00", "MAD"));
        String paymentId = createPayment(bookingId, "cancel-" + bookingId);

        mockMvc.perform(post("/api/payments/" + paymentId + "/cancel").with(customer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void apiRefundsOnceForTheSameIdempotencyKey() throws Exception {
        UUID bookingId = UUID.randomUUID();
        when(bookingClient.getBooking(bookingId)).thenReturn(payable(bookingId, "100.00", "MAD"));
        String paymentId = createPayment(bookingId, "refund-pay-" + bookingId);

        mockMvc.perform(post("/api/payments/" + paymentId + "/simulate")
                        .with(customer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"SUCCEEDED\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/payments/" + paymentId + "/refund")
                        .with(customer())
                        .header("Idempotency-Key", "refund-" + paymentId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":40.00}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PARTIALLY_REFUNDED"))
                .andExpect(jsonPath("$.refundedAmount").value(40.00));

        mockMvc.perform(post("/api/payments/" + paymentId + "/refund")
                        .with(customer())
                        .header("Idempotency-Key", "refund-" + paymentId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":40.00}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refundedAmount").value(40.00));

        mockMvc.perform(post("/api/payments/" + paymentId + "/refund")
                        .with(customer())
                        .header("Idempotency-Key", "refund-" + paymentId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":10.00}"))
                .andExpect(status().isConflict());

        org.assertj.core.api.Assertions.assertThat(outboxRepo.findAll())
                .anyMatch(message -> "PaymentRefunded".equals(message.getEventType())
                        && paymentId.equals(message.getPaymentId().toString()));
    }

    @Test
    void apiRejectsAReusedKeyWithADifferentBooking() throws Exception {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        when(bookingClient.getBooking(any())).thenAnswer(inv -> {
            UUID id = inv.getArgument(0);
            return payable(id, "10.00", "MAD");
        });
        String key = "conflict-" + first;
        mockMvc.perform(post("/api/payments")
                        .with(customer())
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(first)))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/payments")
                        .with(customer())
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(second)))
                .andExpect(status().isConflict());
    }

    @Test
    void apiRejectsCardFieldsAMissingKeyAndHidesAnotherCustomersPayment() throws Exception {
        UUID bookingId = UUID.randomUUID();
        when(bookingClient.getBooking(bookingId)).thenReturn(payable(bookingId, "10.00", "MAD"));

        mockMvc.perform(post("/api/payments")
                        .with(customer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(bookingId)))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/payments")
                        .with(customer())
                        .header("Idempotency-Key", "card-" + bookingId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"bookingId":"%s","cardNumber":"4242424242424242"}
                                """.formatted(bookingId)))
                .andExpect(status().isBadRequest());

        String location = mockMvc.perform(post("/api/payments")
                        .with(customer())
                        .header("Idempotency-Key", "own-" + bookingId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(bookingId)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getHeader("Location");

        mockMvc.perform(get(URI.create(location)).with(otherCustomer()))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/payments/" + UUID.randomUUID()).with(customer()))
                .andExpect(status().isNotFound());
    }

    @Test
    void apiReturnsNotFoundWhenBookingDoesNotExist() throws Exception {
        UUID bookingId = UUID.randomUUID();
        when(bookingClient.getBooking(bookingId)).thenThrow(bookingError(bookingId, 404));

        mockMvc.perform(post("/api/payments")
                        .with(customer())
                        .header("Idempotency-Key", "missing-" + bookingId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(bookingId)))
                .andExpect(status().isNotFound());
    }

    @Test
    void apiReturnsNotFoundWhenTheBookingMissIsWrapped() throws Exception {
        UUID bookingId = UUID.randomUUID();
        when(bookingClient.getBooking(bookingId)).thenThrow(
                new RuntimeException("circuit breaker wrapper", bookingError(bookingId, 404)));

        mockMvc.perform(post("/api/payments")
                        .with(customer())
                        .header("Idempotency-Key", "wrapped-" + bookingId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(bookingId)))
                .andExpect(status().isNotFound());
    }

    @Test
    void apiReturnsNotFoundWhenTheBookingErrorCannotBeDecoded() throws Exception {
        UUID bookingId = UUID.randomUUID();
        feign.Request request = feign.Request.create(
                feign.Request.HttpMethod.GET,
                "/api/v1/internal/bookings/" + bookingId,
                java.util.Map.of(),
                null,
                java.nio.charset.StandardCharsets.UTF_8,
                null);
        when(bookingClient.getBooking(bookingId)).thenThrow(
                new feign.codec.DecodeException(404, "Booking error payload", request));

        mockMvc.perform(post("/api/payments")
                        .with(customer())
                        .header("Idempotency-Key", "decode-" + bookingId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(bookingId)))
                .andExpect(status().isNotFound());
    }

    @Test
    void apiReturnsUnavailableWhenBookingRejectsTheMachineToken() throws Exception {
        UUID bookingId = UUID.randomUUID();
        when(bookingClient.getBooking(bookingId)).thenThrow(bookingError(bookingId, 401));

        mockMvc.perform(post("/api/payments")
                        .with(customer())
                        .header("Idempotency-Key", "machine-401-" + bookingId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(bookingId)))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void apiReturnsUnavailableWhenBookingForbidsTheMachineCall() throws Exception {
        UUID bookingId = UUID.randomUUID();
        when(bookingClient.getBooking(bookingId)).thenThrow(bookingError(bookingId, 403));

        mockMvc.perform(post("/api/payments")
                        .with(customer())
                        .header("Idempotency-Key", "machine-403-" + bookingId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(bookingId)))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void apiReturnsUnavailableWhenBookingServiceIsDown() throws Exception {
        UUID bookingId = UUID.randomUUID();
        when(bookingClient.getBooking(bookingId)).thenThrow(bookingError(bookingId, 503));

        mockMvc.perform(post("/api/payments")
                        .with(customer())
                        .header("Idempotency-Key", "down-" + bookingId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(bookingId)))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void apiRejectsInsufficientRole() throws Exception {
        mockMvc.perform(post("/api/payments")
                        .with(jwt().jwt(j -> j.subject(customerId.toString()).audience(java.util.List.of("payment-service")))
                                .authorities(new SimpleGrantedAuthority("ROLE_ORGANIZER")))
                        .header("Idempotency-Key", "role")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(UUID.randomUUID())))
                .andExpect(status().isForbidden());
    }

    private String createPayment(UUID bookingId, String key) throws Exception {
        String location = mockMvc.perform(post("/api/payments")
                        .with(customer())
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(bookingId)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getHeader("Location");
        return paymentId(location);
    }

    private JwtRequestPostProcessor customer() {
        return jwt().jwt(j -> j.subject(customerId.toString()).claim("preferred_username", "sara"))
                .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
    }

    private JwtRequestPostProcessor otherCustomer() {
        return jwt().jwt(j -> j.subject(UUID.randomUUID().toString()))
                .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
    }

    private BookingSnapshot payable(UUID bookingId, String amount, String currency) {
        return new BookingSnapshot(
                bookingId, customerId, "PENDING_PAYMENT", new BigDecimal(amount), currency, Instant.now().plusSeconds(600));
    }

    private static String paymentId(String location) {
        return URI.create(location).getPath().substring("/api/payments/".length());
    }

    private static feign.FeignException bookingError(UUID bookingId, int status) {
        return feign.FeignException.errorStatus(
                "getBooking",
                feign.Response.builder()
                        .status(status)
                        .reason("booking")
                        .request(feign.Request.create(
                                feign.Request.HttpMethod.GET,
                                "/api/v1/internal/bookings/" + bookingId,
                                java.util.Map.of(),
                                null,
                                java.nio.charset.StandardCharsets.UTF_8,
                                null))
                        .build());
    }

    private static String body(UUID bookingId) {
        return """
                {"bookingId":"%s"}
                """.formatted(bookingId);
    }
}
