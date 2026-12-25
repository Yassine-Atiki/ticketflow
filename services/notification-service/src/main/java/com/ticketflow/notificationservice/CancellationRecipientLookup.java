package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.client.BookingNotificationClient;
import com.ticketflow.notificationservice.dto.CancellationRecipientResponse;
import com.ticketflow.notificationservice.dto.CancellationRecipientsPageResponse;
import feign.FeignException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Reads the durable, pre-compensation recipients list built by Booking Service during the
 * cancellation saga. The list is immutable once the cancellation reaches COMPLETED status,
 * which makes it the authoritative source for who must receive a cancellation notification.
 *
 * <p><strong>This list is NOT the set of currently-CONFIRMED bookings.</strong> Callers must
 * never use {@link BookingNotificationLookup#confirmedBookings} as a substitute: bookings may
 * already be CANCELLED by the time Notification acts on them.</p>
 *
 * <p>Error semantics (all errors stay bounded-retryable, never silently skipped):</p>
 * <ul>
 *   <li>404 — cancellation unknown: returns {@link Result#notFound()}</li>
 *   <li>409 — cancellation still PENDING: returns {@link Result#pending()}</li>
 *   <li>400 — pagination invalid on our side: programming error, thrown as
 *       {@link IllegalArgumentException}</li>
 *   <li>401, 403, 5xx, timeout — transient failure: thrown as
 *       {@link IllegalStateException} without leaking the response body</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(name = "notification.booking.enabled", havingValue = "true")
public class CancellationRecipientLookup {

    static final int DEFAULT_PAGE_SIZE = 50;

    private final BookingNotificationClient bookingClient;

    public CancellationRecipientLookup(BookingNotificationClient bookingClient) {
        this.bookingClient = bookingClient;
    }

    /**
     * Fetches all pages of the recipients list for the given completed cancellation and returns
     * them as a deduplicated, immutable list ordered by the natural page order from Booking.
     *
     * @param eventId        event identifier (must match the cancellation record in Booking)
     * @param cancellationId cancellation identifier
     * @return a {@link Result} describing the outcome; never null
     * @throws IllegalArgumentException if eventId or cancellationId is null
     * @throws IllegalStateException    on transient HTTP or connectivity failure
     */
    public Result findAll(UUID eventId, UUID cancellationId) {
        if (eventId == null || cancellationId == null) {
            throw new IllegalArgumentException(
                    "eventId and cancellationId must not be null");
        }

        List<CancellationRecipientResponse> accumulated = new ArrayList<>();
        Set<UUID> seenBookingIds = new HashSet<>();
        int page = 0;

        while (true) {
            CancellationRecipientsPageResponse response;
            try {
                response = fetchPage(eventId, cancellationId, page, DEFAULT_PAGE_SIZE);
            } catch (CancellationNotFoundException e) {
                return Result.notFound();
            } catch (CancellationPendingException e) {
                return Result.pending();
            }

            if (response == null) {
                // Should not happen (Feign throws on 4xx/5xx), but guard anyway
                throw new IllegalStateException(
                        "Cancellation recipients response is null");
            }

            if (!response.complete()) {
                throw new IllegalStateException(
                        "Cancellation recipients response is incomplete");
            }

            if (!response.consistentWith(eventId, cancellationId, page, DEFAULT_PAGE_SIZE)) {
                throw new IllegalStateException(
                        "Cancellation recipients response is inconsistent");
            }

            for (CancellationRecipientResponse entry : response.content()) {
                if (entry == null || !entry.complete()) {
                    throw new IllegalStateException(
                            "Cancellation recipients response contains an incomplete entry");
                }
                if (!seenBookingIds.add(entry.bookingId())) {
                    throw new IllegalStateException(
                            "Cancellation recipients response contains a duplicate bookingId");
                }
                accumulated.add(entry);
            }

            boolean lastPage = (long) (page + 1) >= response.totalPages();
            if (lastPage) {
                break;
            }
            page++;
        }

        return Result.found(List.copyOf(accumulated));
    }

    /**
     * Fetches a single page. Translates HTTP status codes into the domain Result types,
     * and wraps transient failures as bounded-retryable IllegalStateException.
     */
    CancellationRecipientsPageResponse fetchPage(
            UUID eventId, UUID cancellationId, int page, int size) {

        if (page < 0 || size < 1 || size > DEFAULT_PAGE_SIZE) {
            throw new IllegalArgumentException(
                    "Invalid cancellation recipients pagination: page=" + page + " size=" + size);
        }

        try {
            return bookingClient.findCancellationRecipients(
                    eventId, cancellationId, page, size);
        } catch (FeignException.NotFound notFound) {
            throw new CancellationNotFoundException();
        } catch (FeignException.Conflict conflict) {
            throw new CancellationPendingException();
        } catch (FeignException.BadRequest badRequest) {
            throw new IllegalArgumentException(
                    "Booking rejected cancellation recipients pagination request");
        } catch (FeignException otherFailure) {
            // 401, 403, 5xx, timeout — never leak response body
            throw new IllegalStateException(
                    "Cancellation recipients lookup failed");
        }
    }

    // -------------------------------------------------------------------------
    // Result type — avoids exception-driven flow for expected business outcomes
    // -------------------------------------------------------------------------

    public sealed interface Result permits Result.Found, Result.NotFound, Result.Pending {

        static Result found(List<CancellationRecipientResponse> recipients) {
            return new Found(recipients);
        }

        static Result notFound() {
            return new NotFound();
        }

        static Result pending() {
            return new Pending();
        }

        /** Cancellation is COMPLETED and recipients were retrieved. */
        record Found(List<CancellationRecipientResponse> recipients) implements Result {}

        /** The (eventId, cancellationId) pair is unknown in Booking Service (HTTP 404). */
        record NotFound() implements Result {}

        /**
         * The cancellation exists but its status is still PENDING (HTTP 409).
         * The caller should retry later once the saga has completed.
         */
        record Pending() implements Result {}
    }

    // -------------------------------------------------------------------------
    // Internal exceptions (translated from Feign HTTP codes inside fetchPage)
    // -------------------------------------------------------------------------

    static final class CancellationNotFoundException extends RuntimeException {
        CancellationNotFoundException() {
            super("Cancellation not found");
        }
    }

    static final class CancellationPendingException extends RuntimeException {
        CancellationPendingException() {
            super("Cancellation is still pending");
        }
    }
}
