package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.client.BookingNotificationClient;
import com.ticketflow.notificationservice.dto.BookingNotificationSnapshotResponse;
import com.ticketflow.notificationservice.dto.CancellationRecipientResponse;
import com.ticketflow.notificationservice.dto.CancellationRecipientsPageResponse;
import feign.FeignException;
import feign.Request;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CancellationRecipientLookupTest {

    private static final UUID EVENT_ID = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final UUID CANCELLATION_ID = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002");

    // -------------------------------------------------------------------------
    // Nominal cases
    // -------------------------------------------------------------------------

    @Test
    void returnsFoundWithSinglePageWhenCancellationIsCompleted() {
        var r1 = recipient(UUID.randomUUID(), UUID.randomUUID());
        var r2 = recipient(UUID.randomUUID(), UUID.randomUUID());
        var lookup = lookupReturning(singlePage(List.of(r1, r2)));

        var result = lookup.findAll(EVENT_ID, CANCELLATION_ID);

        assertThat(result).isInstanceOf(CancellationRecipientLookup.Result.Found.class);
        var found = (CancellationRecipientLookup.Result.Found) result;
        assertThat(found.recipients()).containsExactly(r1, r2);
    }

    @Test
    void returnsFoundWithEmptyListWhenNoRecipientsExist() {
        var lookup = lookupReturning(emptyPage());

        var result = lookup.findAll(EVENT_ID, CANCELLATION_ID);

        assertThat(result).isInstanceOf(CancellationRecipientLookup.Result.Found.class);
        assertThat(((CancellationRecipientLookup.Result.Found) result).recipients()).isEmpty();
    }

    @Test
    void accumulatesMultiplePagesIntoOneList() {
        var page0Recipients = List.of(recipient(UUID.randomUUID(), UUID.randomUUID()),
                recipient(UUID.randomUUID(), UUID.randomUUID()));
        var page1Recipients = List.of(recipient(UUID.randomUUID(), UUID.randomUUID()));

        // Page 0: 2 entries, totalElements=3, totalPages=2 — size matches DEFAULT_PAGE_SIZE
        var page0 = new CancellationRecipientsPageResponse(
                CANCELLATION_ID, EVENT_ID, page0Recipients, 0, 50, 3L, 1L);
        // Page 0 fits in a single page of size 50 (3 entries < 50), so totalPages=1 and there
        // is no second page. For a true multi-page test we need to use size=1 or size=2.
        // Since DEFAULT_PAGE_SIZE=50, we control it via fetchPage. Use a custom size in the
        // multi-page client and call fetchPage directly to test accumulation.
        // Instead, we test via findAll by injecting a client that serves two pages at size=50:
        // page 0: 50 entries, page 1: 3 entries, totalElements=53, totalPages=2.
        int pageSize = CancellationRecipientLookup.DEFAULT_PAGE_SIZE;
        var p0Entries = new ArrayList<CancellationRecipientResponse>();
        for (int i = 0; i < pageSize; i++) {
            p0Entries.add(recipient(UUID.randomUUID(), UUID.randomUUID()));
        }
        var p1Entries = List.of(
                recipient(UUID.randomUUID(), UUID.randomUUID()),
                recipient(UUID.randomUUID(), UUID.randomUUID()),
                recipient(UUID.randomUUID(), UUID.randomUUID()));

        long total = pageSize + p1Entries.size();
        var realPage0 = new CancellationRecipientsPageResponse(
                CANCELLATION_ID, EVENT_ID, p0Entries, 0, pageSize, total, 2L);
        var realPage1 = new CancellationRecipientsPageResponse(
                CANCELLATION_ID, EVENT_ID, p1Entries, 1, pageSize, total, 2L);

        var lookup = new CancellationRecipientLookup(multiPageClient(List.of(realPage0, realPage1)));
        var result = lookup.findAll(EVENT_ID, CANCELLATION_ID);

        assertThat(result).isInstanceOf(CancellationRecipientLookup.Result.Found.class);
        var found = (CancellationRecipientLookup.Result.Found) result;
        assertThat(found.recipients()).hasSize((int) total)
                .containsExactlyElementsOf(concat(p0Entries, p1Entries));
    }

    @Test
    void accumulatesExactlyFiftyPagesOfFiftyEntries() {
        // 50 pages × 50 entries = 2500 total recipients (boundary test)
        int pagesCount = 50;
        int pageSize = 50;
        long total = (long) pagesCount * pageSize;
        long totalPages = pagesCount;

        var allPages = new ArrayList<CancellationRecipientsPageResponse>();
        for (int p = 0; p < pagesCount; p++) {
            var entries = new ArrayList<CancellationRecipientResponse>();
            for (int i = 0; i < pageSize; i++) {
                entries.add(recipient(UUID.randomUUID(), UUID.randomUUID()));
            }
            allPages.add(new CancellationRecipientsPageResponse(
                    CANCELLATION_ID, EVENT_ID, entries, p, pageSize, total, totalPages));
        }

        var lookup = new CancellationRecipientLookup(multiPageClient(allPages));
        var result = lookup.findAll(EVENT_ID, CANCELLATION_ID);

        assertThat(result).isInstanceOf(CancellationRecipientLookup.Result.Found.class);
        assertThat(((CancellationRecipientLookup.Result.Found) result).recipients()).hasSize(2500);
    }

    // -------------------------------------------------------------------------
    // Business outcomes: notFound and pending
    // -------------------------------------------------------------------------

    @Test
    void returnsNotFoundWhenBookingReturns404() {
        var lookup = lookupThrowing(notFound());
        var result = lookup.findAll(EVENT_ID, CANCELLATION_ID);
        assertThat(result).isInstanceOf(CancellationRecipientLookup.Result.NotFound.class);
    }

    @Test
    void returnsPendingWhenBookingReturns409() {
        var lookup = lookupThrowing(conflict());
        var result = lookup.findAll(EVENT_ID, CANCELLATION_ID);
        assertThat(result).isInstanceOf(CancellationRecipientLookup.Result.Pending.class);
    }

    // -------------------------------------------------------------------------
    // Input validation
    // -------------------------------------------------------------------------

    @Test
    void rejectsNullEventId() {
        var lookup = lookupReturning(emptyPage());
        assertThatThrownBy(() -> lookup.findAll(null, CANCELLATION_ID))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsNullCancellationId() {
        var lookup = lookupReturning(emptyPage());
        assertThatThrownBy(() -> lookup.findAll(EVENT_ID, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsInvalidPaginationParametersInFetchPage() {
        var lookup = lookupReturning(emptyPage());
        assertThatThrownBy(() -> lookup.fetchPage(EVENT_ID, CANCELLATION_ID, -1, 50))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> lookup.fetchPage(EVENT_ID, CANCELLATION_ID, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> lookup.fetchPage(EVENT_ID, CANCELLATION_ID, 0, 51))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void translates400FromBookingToIllegalArgument() {
        var lookup = lookupThrowing(badRequest());
        assertThatThrownBy(() -> lookup.fetchPage(EVENT_ID, CANCELLATION_ID, 0, 50))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // -------------------------------------------------------------------------
    // Transient / infrastructure failures
    // -------------------------------------------------------------------------

    @Test
    void wraps5xxAndTimeoutAsRetryableFailuresWithoutLeakingBody() {
        for (FeignException failure : new FeignException[]{
                serviceUnavailable(), unauthorized(), forbidden(),
                Mockito.mock(FeignException.class)}) {
            var lookup = lookupThrowing(failure);
            assertThatThrownBy(() -> lookup.findAll(EVENT_ID, CANCELLATION_ID))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Cancellation recipients lookup failed");
        }
    }

    // -------------------------------------------------------------------------
    // Response validation
    // -------------------------------------------------------------------------

    @Test
    void rejectsNullResponseBody() {
        var client = singlePageClient(null);
        var lookup = new CancellationRecipientLookup(client);
        assertThatThrownBy(() -> lookup.findAll(EVENT_ID, CANCELLATION_ID))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsIncompleteResponseEnvelope() {
        // Missing totalElements
        var missingTotal = new CancellationRecipientsPageResponse(
                CANCELLATION_ID, EVENT_ID, List.of(), 0, 50, null, 0L);
        assertThatThrownBy(() ->
                new CancellationRecipientLookup(singlePageClient(missingTotal))
                        .findAll(EVENT_ID, CANCELLATION_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("incomplete");

        // Missing cancellationId
        var missingId = new CancellationRecipientsPageResponse(
                null, EVENT_ID, List.of(), 0, 50, 0L, 0L);
        assertThatThrownBy(() ->
                new CancellationRecipientLookup(singlePageClient(missingId))
                        .findAll(EVENT_ID, CANCELLATION_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("incomplete");
    }

    @Test
    void rejectsInconsistentIdentifiersInResponse() {
        // Response echoes a different eventId
        var wrongEvent = new CancellationRecipientsPageResponse(
                CANCELLATION_ID, UUID.randomUUID(), List.of(), 0, 50, 0L, 0L);
        assertThatThrownBy(() ->
                new CancellationRecipientLookup(singlePageClient(wrongEvent))
                        .findAll(EVENT_ID, CANCELLATION_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("inconsistent");

        // Response echoes a different cancellationId
        var wrongCancellation = new CancellationRecipientsPageResponse(
                UUID.randomUUID(), EVENT_ID, List.of(), 0, 50, 0L, 0L);
        assertThatThrownBy(() ->
                new CancellationRecipientLookup(singlePageClient(wrongCancellation))
                        .findAll(EVENT_ID, CANCELLATION_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("inconsistent");
    }

    @Test
    void rejectsInconsistentPaginationMetadata() {
        // Wrong page echo
        var wrongPageEcho = new CancellationRecipientsPageResponse(
                CANCELLATION_ID, EVENT_ID,
                List.of(recipient(UUID.randomUUID(), UUID.randomUUID())),
                1, 50, 1L, 1L);
        assertThatThrownBy(() ->
                new CancellationRecipientLookup(singlePageClient(wrongPageEcho))
                        .findAll(EVENT_ID, CANCELLATION_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("inconsistent");

        // Wrong totalPages (2 entries, size 50 → should be 1 page, not 2)
        var wrongTotalPages = new CancellationRecipientsPageResponse(
                CANCELLATION_ID, EVENT_ID,
                List.of(recipient(UUID.randomUUID(), UUID.randomUUID()),
                        recipient(UUID.randomUUID(), UUID.randomUUID())),
                0, 50, 2L, 2L);
        assertThatThrownBy(() ->
                new CancellationRecipientLookup(singlePageClient(wrongTotalPages))
                        .findAll(EVENT_ID, CANCELLATION_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("inconsistent");
    }

    @Test
    void rejectsAnIncompleteEntryInsideContent() {
        // bookingId is null
        var nullBookingId = new CancellationRecipientsPageResponse(
                CANCELLATION_ID, EVENT_ID,
                List.of(new CancellationRecipientResponse(null, UUID.randomUUID())),
                0, 50, 1L, 1L);
        assertThatThrownBy(() ->
                new CancellationRecipientLookup(singlePageClient(nullBookingId))
                        .findAll(EVENT_ID, CANCELLATION_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("incomplete entry");

        // customerId is null
        var nullCustomerId = new CancellationRecipientsPageResponse(
                CANCELLATION_ID, EVENT_ID,
                List.of(new CancellationRecipientResponse(UUID.randomUUID(), null)),
                0, 50, 1L, 1L);
        assertThatThrownBy(() ->
                new CancellationRecipientLookup(singlePageClient(nullCustomerId))
                        .findAll(EVENT_ID, CANCELLATION_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("incomplete entry");
    }

    @Test
    void rejectsDuplicateBookingIdsAcrossAllPages() {
        UUID sharedBookingId = UUID.randomUUID();
        UUID customerId1 = UUID.randomUUID();
        UUID customerId2 = UUID.randomUUID();

        // Page 0: contains sharedBookingId
        var page0 = new CancellationRecipientsPageResponse(
                CANCELLATION_ID, EVENT_ID,
                List.of(new CancellationRecipientResponse(sharedBookingId, customerId1)),
                0, 50, 2L, 1L);

        // Page 0 also contains the same sharedBookingId — duplicate within page
        var pageWithDuplicate = new CancellationRecipientsPageResponse(
                CANCELLATION_ID, EVENT_ID,
                List.of(new CancellationRecipientResponse(sharedBookingId, customerId1),
                        new CancellationRecipientResponse(sharedBookingId, customerId2)),
                0, 50, 2L, 1L);

        assertThatThrownBy(() ->
                new CancellationRecipientLookup(singlePageClient(pageWithDuplicate))
                        .findAll(EVENT_ID, CANCELLATION_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("duplicate bookingId");
    }

    @Test
    void rejectsDuplicateBookingIdsSpanningTwoPages() {
        UUID sharedBookingId = UUID.randomUUID();
        UUID customerId1 = UUID.randomUUID();
        UUID customerId2 = UUID.randomUUID();

        int pageSize = CancellationRecipientLookup.DEFAULT_PAGE_SIZE;

        // Page 0: 50 entries including sharedBookingId, totalElements=51, totalPages=2
        var p0Entries = new ArrayList<CancellationRecipientResponse>();
        p0Entries.add(new CancellationRecipientResponse(sharedBookingId, customerId1));
        for (int i = 1; i < pageSize; i++) {
            p0Entries.add(recipient(UUID.randomUUID(), UUID.randomUUID()));
        }
        var page0 = new CancellationRecipientsPageResponse(
                CANCELLATION_ID, EVENT_ID, p0Entries, 0, pageSize, 51L, 2L);

        // Page 1: 1 entry — same sharedBookingId as page 0 (cross-page duplicate)
        var page1 = new CancellationRecipientsPageResponse(
                CANCELLATION_ID, EVENT_ID,
                List.of(new CancellationRecipientResponse(sharedBookingId, customerId2)),
                1, pageSize, 51L, 2L);

        assertThatThrownBy(() ->
                new CancellationRecipientLookup(multiPageClient(List.of(page0, page1)))
                        .findAll(EVENT_ID, CANCELLATION_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("duplicate bookingId");
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static CancellationRecipientLookup lookupReturning(
            CancellationRecipientsPageResponse response) {
        return new CancellationRecipientLookup(singlePageClient(response));
    }

    private static CancellationRecipientLookup lookupThrowing(FeignException failure) {
        return new CancellationRecipientLookup(throwingClient(failure));
    }

    private static CancellationRecipientsPageResponse singlePage(
            List<CancellationRecipientResponse> entries) {
        return new CancellationRecipientsPageResponse(
                CANCELLATION_ID, EVENT_ID, entries,
                0, 50, (long) entries.size(),
                entries.isEmpty() ? 0L : 1L);
    }

    private static CancellationRecipientsPageResponse emptyPage() {
        return singlePage(List.of());
    }

    private static CancellationRecipientResponse recipient(UUID bookingId, UUID customerId) {
        return new CancellationRecipientResponse(bookingId, customerId);
    }

    private static BookingNotificationClient singlePageClient(
            CancellationRecipientsPageResponse response) {
        return new StubClient() {
            @Override
            public CancellationRecipientsPageResponse findCancellationRecipients(
                    UUID eventId, UUID cancellationId, int page, int size) {
                return response;
            }
        };
    }

    private static BookingNotificationClient multiPageClient(
            List<CancellationRecipientsPageResponse> pages) {
        return new StubClient() {
            int callIndex = 0;

            @Override
            public CancellationRecipientsPageResponse findCancellationRecipients(
                    UUID eventId, UUID cancellationId, int page, int size) {
                assertThat(callIndex).isLessThan(pages.size());
                return pages.get(callIndex++);
            }
        };
    }

    private static BookingNotificationClient throwingClient(FeignException failure) {
        return new StubClient() {
            @Override
            public CancellationRecipientsPageResponse findCancellationRecipients(
                    UUID eventId, UUID cancellationId, int page, int size) {
                throw failure;
            }
        };
    }

    /** Base stub — all other methods throw UnsupportedOperationException. */
    private abstract static class StubClient implements BookingNotificationClient {

        @Override
        public BookingNotificationSnapshotResponse findNotificationSnapshot(UUID bookingId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public com.ticketflow.notificationservice.dto.NotificationEventBookingsPageResponse listEventBookings(
                UUID eventId, String status, int page, int size) {
            throw new UnsupportedOperationException();
        }
    }

    private static List<CancellationRecipientResponse> concat(
            List<CancellationRecipientResponse> a, List<CancellationRecipientResponse> b) {
        var result = new ArrayList<>(a);
        result.addAll(b);
        return result;
    }

    // -------------------------------------------------------------------------
    // Feign exception factories
    // -------------------------------------------------------------------------

    private static FeignException.NotFound notFound() {
        return new FeignException.NotFound("cancellation not found", req(), null, Map.of());
    }

    private static FeignException.Conflict conflict() {
        return new FeignException.Conflict("cancellation pending", req(), null, Map.of());
    }

    private static FeignException.BadRequest badRequest() {
        return new FeignException.BadRequest("bad pagination", req(), null, Map.of());
    }

    private static FeignException.ServiceUnavailable serviceUnavailable() {
        return new FeignException.ServiceUnavailable("booking down", req(), null, Map.of());
    }

    private static FeignException.Unauthorized unauthorized() {
        return new FeignException.Unauthorized("unauthorized", req(), null, Map.of());
    }

    private static FeignException.Forbidden forbidden() {
        return new FeignException.Forbidden("forbidden", req(), null, Map.of());
    }

    private static Request req() {
        return Request.create(Request.HttpMethod.GET,
                "/api/v1/internal/events/" + EVENT_ID
                        + "/cancellations/" + CANCELLATION_ID + "/recipients",
                Map.of(), null, StandardCharsets.UTF_8, null);
    }
}
