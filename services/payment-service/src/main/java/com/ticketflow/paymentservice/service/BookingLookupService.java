package com.ticketflow.paymentservice.service;

import com.ticketflow.paymentservice.client.BookingClient;
import com.ticketflow.paymentservice.client.BookingSnapshot;
import com.ticketflow.paymentservice.exceptions.BookingNotFoundException;
import com.ticketflow.paymentservice.exceptions.BookingUnavailableException;
import feign.FeignException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class BookingLookupService {

    private final BookingClient bookings;
    private final CircuitBreakerRegistry circuitBreakers;

    public BookingLookupService(BookingClient bookings, CircuitBreakerRegistry circuitBreakers) {
        this.bookings = bookings;
        this.circuitBreakers = circuitBreakers;
    }

    public BookingSnapshot requireBooking(UUID bookingId) {
        BookingSnapshot snapshot;
        try {
            snapshot = circuitBreakers.circuitBreaker("booking-service")
                    .executeSupplier(() -> fetchBooking(bookingId));
        } catch (CallNotPermittedException ex) {
            throw new BookingUnavailableException();
        } catch (BookingUnavailableException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            if (isMissingBooking(ex)) {
                throw new BookingNotFoundException(bookingId);
            }
            throw new BookingUnavailableException(ex);
        }
        if (snapshot == null) {
            throw new BookingNotFoundException(bookingId);
        }
        return snapshot;
    }

    public BookingSnapshot requireOwnedBooking(UUID bookingId, UUID customerId, boolean admin) {
        BookingSnapshot snapshot = requireBooking(bookingId);
        if (!admin && (snapshot.customerId() == null || !snapshot.customerId().equals(customerId))) {
            throw new BookingNotFoundException(bookingId);
        }
        return snapshot;
    }

    /**
     * A Booking 404 is a completed business answer. Returning no snapshot keeps
     * the circuit closed. Timeouts, 5xx and rejected machine tokens stay failures.
     */
    private BookingSnapshot fetchBooking(UUID bookingId) {
        try {
            BookingSnapshot snapshot = bookings.getBooking(bookingId);
            if (snapshot == null || snapshot.id() == null) {
                throw new BookingUnavailableException();
            }
            return snapshot;
        } catch (BookingNotFoundException ex) {
            return null;
        } catch (FeignException ex) {
            if (ex.status() == 404 || isMissingBooking(ex)) {
                return null;
            }
            throw new BookingUnavailableException(ex);
        } catch (RuntimeException ex) {
            if (ex instanceof BookingUnavailableException) {
                throw ex;
            }
            if (isMissingBooking(ex)) {
                return null;
            }
            throw new BookingUnavailableException(ex);
        }
    }

    private static boolean isMissingBooking(Throwable cause) {
        for (Throwable current = cause; current != null; current = current.getCause()) {
            if (current instanceof BookingNotFoundException) {
                return true;
            }
            if (current instanceof FeignException feign && feign.status() == 404) {
                return true;
            }
        }
        return false;
    }
}
