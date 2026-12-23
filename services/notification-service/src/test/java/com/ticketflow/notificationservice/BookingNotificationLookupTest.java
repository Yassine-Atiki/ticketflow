package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.client.BookingNotificationClient;
import com.ticketflow.notificationservice.dto.BookingNotificationSnapshotResponse;
import feign.FeignException;
import feign.Request;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BookingNotificationLookupTest {

    private static final UUID BOOKING_ID = UUID.randomUUID();
    private static final UUID CUSTOMER_ID = UUID.randomUUID();
    private static final UUID EVENT_ID = UUID.randomUUID();

    @Test
    void mapsTheFourValidatedSnapshotFields() {
        var lookup = new BookingNotificationLookup(clientReturning(
                new BookingNotificationSnapshotResponse(BOOKING_ID, CUSTOMER_ID, EVENT_ID, "CONFIRMED")));
        assertThat(lookup.findSnapshot(BOOKING_ID)).contains(
                new BookingNotificationSnapshotResponse(BOOKING_ID, CUSTOMER_ID, EVENT_ID, "CONFIRMED"));
        assertThat(lookup.confirmedBooking(BOOKING_ID)).isTrue();
    }

    @Test
    void treatsAnyStatusOtherThanConfirmedAsNotConfirmed() {
        for (String status : new String[]{"PENDING_PAYMENT", "EXPIRED", "CANCELLED", "unknown"}) {
            var lookup = new BookingNotificationLookup(clientReturning(
                    new BookingNotificationSnapshotResponse(BOOKING_ID, CUSTOMER_ID, EVENT_ID, status)));
            assertThat(lookup.confirmedBooking(BOOKING_ID)).as(status).isFalse();
        }
    }

    @Test
    void returnsAnEmptySnapshotWhenTheBookingIsUnknown() {
        var lookup = new BookingNotificationLookup(clientThrowing(notFound()));
        assertThat(lookup.findSnapshot(BOOKING_ID)).isEmpty();
        assertThat(lookup.confirmedBooking(BOOKING_ID)).isFalse();
    }

    @Test
    void reportsAnIncompleteResponseAsARetryableFailure() {
        var missingStatus = new BookingNotificationLookup(clientReturning(
                new BookingNotificationSnapshotResponse(BOOKING_ID, CUSTOMER_ID, EVENT_ID, null)));
        assertThatThrownBy(() -> missingStatus.findSnapshot(BOOKING_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("incomplete");
        var missingCustomer = new BookingNotificationLookup(clientReturning(
                new BookingNotificationSnapshotResponse(BOOKING_ID, null, EVENT_ID, "CONFIRMED")));
        assertThatThrownBy(() -> missingCustomer.findSnapshot(BOOKING_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("incomplete");
        var missingCustomerConfirmed = new BookingNotificationLookup(clientReturning(
                new BookingNotificationSnapshotResponse(BOOKING_ID, null, EVENT_ID, "CONFIRMED")));
        assertThatThrownBy(() -> missingCustomerConfirmed.confirmedBooking(BOOKING_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("incomplete");
    }

    @Test
    void reportsAMismatchedBookingIdAsARetryableFailure() {
        var mismatched = new BookingNotificationLookup(clientReturning(
                new BookingNotificationSnapshotResponse(
                        UUID.randomUUID(), CUSTOMER_ID, EVENT_ID, "CONFIRMED")));
        assertThatThrownBy(() -> mismatched.findSnapshot(BOOKING_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("does not match");
        assertThatThrownBy(() -> mismatched.confirmedBooking(BOOKING_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("does not match");
    }

    @Test
    void wrapsHttpAndTimeoutFailuresWithoutLeakingTheResponse() {
        for (FeignException failure : new FeignException[]{
                serviceUnavailable(), unauthorized(), forbidden(), Mockito.mock(FeignException.class)}) {
            var lookup = new BookingNotificationLookup(clientThrowing(failure));
            assertThatThrownBy(() -> lookup.findSnapshot(BOOKING_ID))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Booking notification snapshot lookup failed");
            assertThatThrownBy(() -> lookup.confirmedBooking(BOOKING_ID))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Booking notification snapshot lookup failed");
        }
    }

    private static BookingNotificationClient clientReturning(BookingNotificationSnapshotResponse response) {
        return new BookingNotificationClient() {
            @Override
            public BookingNotificationSnapshotResponse findNotificationSnapshot(UUID bookingId) {
                assertThat(bookingId).isEqualTo(BOOKING_ID);
                return response;
            }
        };
    }

    private static BookingNotificationClient clientThrowing(FeignException failure) {
        return new BookingNotificationClient() {
            @Override
            public BookingNotificationSnapshotResponse findNotificationSnapshot(UUID bookingId) {
                throw failure;
            }
        };
    }

    private static FeignException.NotFound notFound() {
        return new FeignException.NotFound("booking not found", request(), null, Map.of());
    }

    private static FeignException.ServiceUnavailable serviceUnavailable() {
        return new FeignException.ServiceUnavailable("booking-service down", request(), null, Map.of());
    }

    private static FeignException.Unauthorized unauthorized() {
        return new FeignException.Unauthorized("unauthorized", request(), null, Map.of());
    }

    private static FeignException.Forbidden forbidden() {
        return new FeignException.Forbidden("forbidden", request(), null, Map.of());
    }

    private static Request request() {
        return Request.create(Request.HttpMethod.GET,
                "/api/v1/internal/bookings/" + BOOKING_ID + "/notification-snapshot",
                Map.of(), null, StandardCharsets.UTF_8, null);
    }
}
