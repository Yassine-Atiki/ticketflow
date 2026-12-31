package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.client.BookingNotificationClient;
import com.ticketflow.notificationservice.dto.BookingNotificationSnapshotResponse;
import feign.FeignException;
import feign.Request;
import java.nio.charset.StandardCharsets;
import java.util.List;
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

            @Override
            public com.ticketflow.notificationservice.dto.NotificationEventBookingsPageResponse listEventBookings(
                    UUID eventId, String status, int page, int size) {
                throw new UnsupportedOperationException("Not used by the snapshot tests");
            }

            @Override
            public com.ticketflow.notificationservice.dto.CancellationRecipientsPageResponse findCancellationRecipients(
                    UUID eventId, UUID cancellationId, int page, int size) {
                throw new UnsupportedOperationException("Not used by the snapshot tests");
            }
        };
    }

    private static BookingNotificationClient clientThrowing(FeignException failure) {
        return new BookingNotificationClient() {
            @Override
            public BookingNotificationSnapshotResponse findNotificationSnapshot(UUID bookingId) {
                throw failure;
            }

            @Override
            public com.ticketflow.notificationservice.dto.NotificationEventBookingsPageResponse listEventBookings(
                    UUID eventId, String status, int page, int size) {
                throw failure;
            }

            @Override
            public com.ticketflow.notificationservice.dto.CancellationRecipientsPageResponse findCancellationRecipients(
                    UUID eventId, UUID cancellationId, int page, int size) {
                throw failure;
            }
        };
    }

    private static BookingNotificationClient listingClient(
            com.ticketflow.notificationservice.dto.NotificationEventBookingsPageResponse pageResponse) {
        return new BookingNotificationClient() {
            @Override
            public BookingNotificationSnapshotResponse findNotificationSnapshot(UUID bookingId) {
                throw new UnsupportedOperationException("Not used by the listing tests");
            }

            @Override
            public com.ticketflow.notificationservice.dto.NotificationEventBookingsPageResponse listEventBookings(
                    UUID eventId, String status, int page, int size) {
                assertThat(eventId).isEqualTo(EVENT_ID);
                assertThat(status).isEqualTo("CONFIRMED");
                assertThat(page).isGreaterThanOrEqualTo(0);
                assertThat(size).isBetween(1, 50);
                return pageResponse;
            }

            @Override
            public com.ticketflow.notificationservice.dto.CancellationRecipientsPageResponse findCancellationRecipients(
                    UUID eventId, UUID cancellationId, int page, int size) {
                throw new UnsupportedOperationException("Not used by the listing tests");
            }
        };
    }

    @Test
    void listsTheConfirmedBookingsOfAnEventPageByPage() {
        var summaries = List.of(
                new com.ticketflow.notificationservice.dto.NotificationBookingSummaryResponse(
                        BOOKING_ID, CUSTOMER_ID, "CONFIRMED"),
                new com.ticketflow.notificationservice.dto.NotificationBookingSummaryResponse(
                        UUID.randomUUID(), CUSTOMER_ID, "CONFIRMED"));
        var lookup = new BookingNotificationLookup(listingClient(page(summaries, 0, 2, 2, 1)));
        assertThat(lookup.confirmedBookings(EVENT_ID, 0, 2)).containsExactlyElementsOf(summaries);
    }

    @Test
    void acceptsAnEmptyPageOfConfirmedBookings() {
        var lookup = new BookingNotificationLookup(listingClient(page(List.of(), 0, 50, 0, 0)));
        assertThat(lookup.confirmedBookings(EVENT_ID, 0, 50)).isEmpty();
    }

    @Test
    void rejectsIncompleteListingResponsesAsRetryableFailures() {
        var missingMetadata = new com.ticketflow.notificationservice.dto.NotificationEventBookingsPageResponse(
                List.of(), null, 2, null, null);
        var missingContent = new com.ticketflow.notificationservice.dto.NotificationEventBookingsPageResponse(
                null, 0, 2, 0L, 0);
        for (var response : new com.ticketflow.notificationservice.dto.NotificationEventBookingsPageResponse[]{
                missingMetadata, missingContent}) {
            var lookup = new BookingNotificationLookup(listingClient(response));
            assertThatThrownBy(() -> lookup.confirmedBookings(EVENT_ID, 0, 2))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("incomplete");
        }
        var incompleteSummary = new com.ticketflow.notificationservice.dto.NotificationEventBookingsPageResponse(
                List.of(new com.ticketflow.notificationservice.dto.NotificationBookingSummaryResponse(
                        BOOKING_ID, null, "CONFIRMED")), 0, 2, 1L, 1);
        var summaryLookup = new BookingNotificationLookup(listingClient(incompleteSummary));
        assertThatThrownBy(() -> summaryLookup.confirmedBookings(EVENT_ID, 0, 2))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("incomplete");
    }

    @Test
    void rejectsInconsistentPaginationMetadata() {
        var wrongPageEcho = page(List.of(summary()), 1, 2, 2, 1);
        var wrongSizeEcho = page(List.of(summary()), 0, 50, 1, 1);
        var wrongTotalPages = page(List.of(summary(), summary()), 0, 2, 2L, 2);
        var oversizedContent = page(List.of(summary(), summary(), summary()), 0, 2, 3, 2);
        for (var response : new com.ticketflow.notificationservice.dto.NotificationEventBookingsPageResponse[]{
                wrongPageEcho, wrongSizeEcho, wrongTotalPages, oversizedContent}) {
            var lookup = new BookingNotificationLookup(listingClient(response));
            assertThatThrownBy(() -> lookup.confirmedBookings(EVENT_ID, 0, 2))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("inconsistent");
        }
    }

    @Test
    void acceptsAPartialFinalPageAndRejectsOutOfRangePages() {
        var partialFinalPage = page(List.of(summary()), 1, 2, 3L, 2);
        var partialLookup = new BookingNotificationLookup(listingClient(partialFinalPage));
        assertThat(partialLookup.confirmedBookings(EVENT_ID, 1, 2)).hasSize(1);
        var beyondLastPage = page(List.of(summary()), 1, 2, 1L, 1);
        var beyondLookup = new BookingNotificationLookup(listingClient(beyondLastPage));
        assertThatThrownBy(() -> beyondLookup.confirmedBookings(EVENT_ID, 1, 2))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("inconsistent");
        var emptyButNonFirstPage = page(List.of(), 1, 2, 0L, 0);
        var emptyLookup = new BookingNotificationLookup(listingClient(emptyButNonFirstPage));
        assertThatThrownBy(() -> emptyLookup.confirmedBookings(EVENT_ID, 1, 2))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("inconsistent");
    }

    @Test
    void rejectsDuplicateBookingIdsInsideOnePage() {
        var first = new com.ticketflow.notificationservice.dto.NotificationBookingSummaryResponse(
                BOOKING_ID, CUSTOMER_ID, "CONFIRMED");
        var duplicated = new com.ticketflow.notificationservice.dto.NotificationEventBookingsPageResponse(
                List.of(first, first), 0, 2, 2L, 1);
        var lookup = new BookingNotificationLookup(listingClient(duplicated));
        assertThatThrownBy(() -> lookup.confirmedBookings(EVENT_ID, 0, 2))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("duplicate booking");
    }

    @Test
    void rejectsUnexpectedBookingStatusesOnTheListing() {
        var unexpected = new com.ticketflow.notificationservice.dto.NotificationEventBookingsPageResponse(
                List.of(new com.ticketflow.notificationservice.dto.NotificationBookingSummaryResponse(
                        BOOKING_ID, CUSTOMER_ID, "CANCELLED")), 0, 2, 1L, 1);
        var lookup = new BookingNotificationLookup(listingClient(unexpected));
        assertThatThrownBy(() -> lookup.confirmedBookings(EVENT_ID, 0, 2))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unexpected booking status");
    }

    @Test
    void rejectsInvalidListingRequestsBeforeAnyCall() {
        var lookup = new BookingNotificationLookup(listingClient(page(List.of(), 0, 50, 0, 0)));
        assertThatThrownBy(() -> lookup.confirmedBookings(null, 0, 50))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> lookup.confirmedBookings(EVENT_ID, -1, 50))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> lookup.confirmedBookings(EVENT_ID, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> lookup.confirmedBookings(EVENT_ID, 0, 51))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void wrapsListingHttpAndTimeoutFailuresWithoutAssumingAnEmptyResult() {
        for (FeignException failure : new FeignException[]{
                serviceUnavailable(), unauthorized(), forbidden(), Mockito.mock(FeignException.class)}) {
            var lookup = new BookingNotificationLookup(clientThrowing(failure));
            assertThatThrownBy(() -> lookup.confirmedBookings(EVENT_ID, 0, 50))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Booking event bookings lookup failed");
        }
    }

    private static com.ticketflow.notificationservice.dto.NotificationBookingSummaryResponse summary() {
        return new com.ticketflow.notificationservice.dto.NotificationBookingSummaryResponse(
                UUID.randomUUID(), CUSTOMER_ID, "CONFIRMED");
    }

    private static com.ticketflow.notificationservice.dto.NotificationEventBookingsPageResponse page(
            java.util.List<com.ticketflow.notificationservice.dto.NotificationBookingSummaryResponse> content,
            int page, int size, long totalElements, int totalPages) {
        return new com.ticketflow.notificationservice.dto.NotificationEventBookingsPageResponse(
                content, page, size, totalElements, totalPages);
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
