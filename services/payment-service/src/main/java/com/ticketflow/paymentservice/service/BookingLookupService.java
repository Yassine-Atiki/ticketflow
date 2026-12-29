package com.ticketflow.paymentservice.service;

import com.ticketflow.paymentservice.client.BookingClient;
import com.ticketflow.paymentservice.client.BookingSnapshot;
import com.ticketflow.paymentservice.exceptions.BookingNotFoundException;
import com.ticketflow.paymentservice.exceptions.BookingUnavailableException;
import feign.FeignException;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class BookingLookupService {

    private final BookingClient bookings;

    public BookingLookupService(BookingClient bookings) {
        this.bookings = bookings;
    }

    public BookingSnapshot requireBooking(UUID bookingId) {
        try {
            BookingSnapshot snapshot = bookings.getBooking(bookingId);
            if (snapshot == null || snapshot.id() == null) {
                throw new BookingUnavailableException();
            }
            return snapshot;
        } catch (FeignException ex) {
            if (ex.status() == 404 || isMissingBooking(ex)) {
                throw new BookingNotFoundException(bookingId);
            }
            throw new BookingUnavailableException(ex);
        } catch (RuntimeException ex) {
            if (ex instanceof BookingNotFoundException || ex instanceof BookingUnavailableException) {
                throw ex;
            }
            if (isMissingBooking(ex)) {
                throw new BookingNotFoundException(bookingId);
            }
            throw new BookingUnavailableException(ex);
        }
    }

    @CircuitBreaker(name = "booking-service", fallbackMethod = "unavailable")
    public BookingSnapshot requireOwnedBooking(UUID bookingId, UUID customerId, boolean admin) {
        BookingSnapshot snapshot = requireBooking(bookingId);
        if (!admin && (snapshot.customerId() == null || !snapshot.customerId().equals(customerId))) {
            throw new BookingNotFoundException(bookingId);
        }
        return snapshot;
    }

    @SuppressWarnings("unused")
    private BookingSnapshot unavailable(UUID bookingId, UUID customerId, boolean admin, Throwable cause) {
        if (isMissingBooking(cause)) {
            throw new BookingNotFoundException(bookingId);
        }
        throw new BookingUnavailableException();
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
