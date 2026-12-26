package com.ticketflow.bookingservice.web;

import com.ticketflow.bookingservice.dto.CreateBookingRequest;
import com.ticketflow.bookingservice.persistence.Booking;
import com.ticketflow.bookingservice.service.BookingCreationRules;
import com.ticketflow.bookingservice.service.BookingCreationService;
import com.ticketflow.bookingservice.service.BookingPricing;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.ticketflow.bookingservice.service.BookingCustomerEligibility;
import static org.mockito.Mockito.mock;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class BookingControllerTest {

    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID EVENT = UUID.randomUUID();
    private static final UUID TIER = UUID.randomUUID();
    private static final UUID BOOKING = UUID.randomUUID();
    private static final String PATH = "/api/v1/bookings";

    private final BookingCreationService service = new BookingCreationService(
            null, // BookingAttemptRepository
            null, // BookingRepository
            null, // BookingIdempotency
            null, // BookingCreationRules
            null, // BookingEventCatalog
            null, // BookingPricing
            null, // BookingCapacity
            mock(BookingCustomerEligibility.class),
            java.time.Duration.ofMinutes(15),
            new DataSourceTransactionManager(), org.mockito.Mockito.mock(com.ticketflow.bookingservice.persistence.EventBookingGuard.class)
    ) {
        @Override
        public Result create(UUID customerId, String key, CreateBookingRequest request) {
            assertEquals(CUSTOMER, customerId);
            assertEquals(EVENT, request.eventId());
            if ("conflict".equals(key)) {
                throw new BookingCreationRules.Violation("IDEMPOTENCY_CONFLICT", "Clé déjà utilisée.");
            }
            var amount = new BigDecimal("150.00");
            var quote = new BookingPricing.Quote(
                    List.of(new BookingPricing.PricedLine(TIER, 2, amount)),
                    new BigDecimal("300.00"), "MAD"
            );
            var now = Instant.parse("2026-12-06T10:00:00Z");
            return new Result(new Booking(BOOKING, customerId, EVENT, key, quote, now,
                    now.plusSeconds(900)), "new".equals(key));
        }
    };
    private final MockMvc mvc =
            MockMvcBuilders.standaloneSetup(new BookingController(service)).build();

    @Test
    void creationRetourne201AvecLocation() throws Exception {
        mvc.perform(request("new").principal(CUSTOMER::toString))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", PATH + "/" + BOOKING))
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.lines[0].quantity").value(2));
    }

    @Test
    void rejeuRetourne200() throws Exception {
        mvc.perform(request("replay").principal(CUSTOMER::toString))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(BOOKING.toString()));
    }

    @Test
    void conflitRetourne409() throws Exception {
        mvc.perform(request("conflict").principal(CUSTOMER::toString))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
    }

    @Test
    void refuseUneDemandeSansIdentiteAuthentifiee() throws Exception {
        mvc.perform(request("new")).andExpect(status().isUnauthorized());
    }

    private static MockHttpServletRequestBuilder request(String key) {
        return post(PATH).header("Idempotency-Key", key).contentType("application/json")
                .content("""
                        {"eventId":"%s","lines":[{"ticketTierId":"%s","quantity":2}]}
                        """.formatted(EVENT, TIER));
    }
}
