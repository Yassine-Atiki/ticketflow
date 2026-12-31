package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.dto.CreateBookingRequest;
import com.ticketflow.bookingservice.persistence.Booking;
import com.ticketflow.bookingservice.persistence.BookingAttemptRepository;
import com.ticketflow.bookingservice.persistence.BookingRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BookingCreationEligibilityTest {

    private final UUID customerId = UUID.randomUUID();

    private final BookingAttemptRepository attempts =
            mock(BookingAttemptRepository.class);

    private final BookingRepository bookings =
            mock(BookingRepository.class);

    private final BookingIdempotency idempotency =
            mock(BookingIdempotency.class);

    private final BookingCreationRules rules =
            mock(BookingCreationRules.class);

    private final BookingEventCatalog catalog =
            mock(BookingEventCatalog.class);

    private final BookingPricing pricing =
            mock(BookingPricing.class);

    private final BookingCapacity capacity =
            mock(BookingCapacity.class);

    private final BookingCustomerEligibility eligibility =
            mock(BookingCustomerEligibility.class);

    private final PlatformTransactionManager transactionManager =
            mock(PlatformTransactionManager.class);

    private final BookingCreationService service =
            new BookingCreationService(
                    attempts,
                    bookings,
                    idempotency,
                    rules,
                    catalog,
                    pricing,
                    capacity,
                    eligibility,
                    Duration.ofMinutes(15),
                    transactionManager, org.mockito.Mockito.mock(com.ticketflow.bookingservice.persistence.EventBookingGuard.class)
            );

    private final CreateBookingRequest request =
            new CreateBookingRequest(
                    UUID.randomUUID(),
                    List.of(
                            new CreateBookingRequest.Line(
                                    UUID.randomUUID(), 2
                            )
                    )
            );

    @ParameterizedTest
    @ValueSource(strings = {
            "CUSTOMER_NOT_FOUND",
            "CUSTOMER_NOT_ELIGIBLE",
            "CUSTOMER_AUTHENTICATION_FAILED",
            "DEPENDENCY_UNAVAILABLE"
    })
    void interditTouteNouvelleReservationSiCustomerRefuse(String code) {

        String key = "customer-refused-test";

        when(idempotency.findReplay(customerId, key, request))
                .thenReturn(Optional.empty());

        when(attempts.findState(customerId, key))
                .thenReturn(Optional.empty());

        doThrow(new BookingCreationRules.Violation(
                code, "Customer refuse la demande"
        )).when(eligibility).requireEligible(customerId);

        var error = assertThrows(
                BookingCreationRules.Violation.class,
                () -> service.create(customerId, key, request)
        );

        assertEquals(code, error.code());

        verify(eligibility).requireEligible(customerId);

        verify(attempts, times(2)).findState(customerId, key);

        verifyNoMoreInteractions(attempts);

        verifyNoInteractions(
                bookings,
                catalog,
                pricing,
                capacity,
                transactionManager
        );
    }

    @Test
    void conserveLeRejeuIdempotentSansAppelerCustomer() {

        String key = "existing-booking";

        Booking existingBooking = mock(Booking.class);

        when(idempotency.findReplay(customerId, key, request))
                .thenReturn(Optional.of(existingBooking));

        var result = service.create(customerId, key, request);

        assertFalse(result.created());
        assertSame(existingBooking, result.booking());

        verifyNoInteractions(
                eligibility,
                attempts,
                bookings,
                catalog,
                pricing,
                capacity,
                transactionManager
        );
    }

    @Test
    void conflitDeClePrioritaireSurCustomer() {

        String key = "conflicting-attempt";

        when(idempotency.findReplay(customerId, key, request))
                .thenReturn(Optional.empty());

        when(attempts.findState(customerId, key))
                .thenReturn(Optional.of(
                        new BookingAttemptRepository.AttemptState(
                                "different-fingerprint", false
                        )
                ));

        var error = assertThrows(
                BookingCreationRules.Violation.class,
                () -> service.create(customerId, key, request)
        );

        assertEquals("IDEMPOTENCY_CONFLICT", error.code());

        verifyNoInteractions(
                eligibility, capacity, transactionManager
        );
    }

    @Test
    void refuseUneTentativeClotureeSansAppelerCustomer() {

        String key = "closed-attempt";

        when(idempotency.findReplay(customerId, key, request))
                .thenReturn(Optional.empty());

        when(attempts.findState(customerId, key))
                .thenReturn(Optional.of(
                        new BookingAttemptRepository.AttemptState(
                                BookingIdempotency.fingerprint(request),
                                true
                        )
                ));

        var error = assertThrows(
                BookingCreationRules.Violation.class,
                () -> service.create(customerId, key, request)
        );

        assertEquals("IDEMPOTENCY_CONFLICT", error.code());

        verifyNoInteractions(
                eligibility, capacity, transactionManager
        );
    }

    @Test
    void retrouveUneReservationConcurrenteMalgreUnEchecCustomer() {

        String key = "concurrent-booking";

        Booking existingBooking = mock(Booking.class);

        when(idempotency.findReplay(customerId, key, request))
                .thenReturn(
                        Optional.empty(),
                        Optional.of(existingBooking)
                );

        doThrow(new BookingCreationRules.Violation(
                "DEPENDENCY_UNAVAILABLE",
                "Customer indisponible"
        )).when(eligibility).requireEligible(customerId);

        var result = service.create(customerId, key, request);

        assertFalse(result.created());
        assertSame(existingBooking, result.booking());

        verifyNoInteractions(
                capacity, transactionManager
        );
    }

}