package com.ticketflow.bookingservice.web;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketflow.bookingservice.persistence.Booking;
import com.ticketflow.bookingservice.persistence.BookingRepository;
import com.ticketflow.bookingservice.service.BookingPricing;
import jakarta.servlet.Filter;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
class InternalBookingAuthTest {

    @Autowired
    WebApplicationContext context;

    @Autowired
    BookingRepository bookings;

    @Autowired
    @Qualifier("springSecurityFilterChain")
    Filter springSecurityFilterChain;

    @MockitoBean
    JwtDecoder jwtDecoder;

    MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(springSecurityFilterChain)
                .build();
    }

    @Test
    void internalReadRequiresThePaymentServiceClient() throws Exception {
        UUID bookingId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(UUID.randomUUID(), 1, new BigDecimal("40.00"))),
                new BigDecimal("40.00"),
                "MAD");
        bookings.saveAndFlush(new Booking(
                bookingId, customerId, UUID.randomUUID(), "internal-" + bookingId,
                quote, Instant.now(), Instant.now().plusSeconds(600)));

        mockMvc.perform(get("/api/v1/internal/bookings/" + bookingId))
                .andExpect(status().isUnauthorized());

        when(jwtDecoder.decode("user-token")).thenReturn(jwt("user-token", customerId.toString(), null));
        mockMvc.perform(get("/api/v1/internal/bookings/" + bookingId)
                        .header("Authorization", "Bearer user-token"))
                .andExpect(status().isForbidden());

        when(jwtDecoder.decode("m2m-token")).thenReturn(
                jwt("m2m-token", "payment-service", "payment-service-m2m"));
        mockMvc.perform(get("/api/v1/internal/bookings/" + bookingId)
                        .header("Authorization", "Bearer m2m-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(bookingId.toString()))
                .andExpect(jsonPath("$.customerId").value(customerId.toString()))
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"));
    }

    private static Jwt jwt(String token, String subject, String azp) {
        var builder = Jwt.withTokenValue(token)
                .header("alg", "none")
                .subject(subject)
                .audience(List.of("booking-service"))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300));
        if (azp != null) {
            builder.claim("azp", azp);
        }
        return builder.build();
    }
}
