package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.dto.CreateBookingRequest;
import com.ticketflow.bookingservice.persistence.Booking;
import com.ticketflow.bookingservice.persistence.BookingRepository;
import com.ticketflow.bookingservice.persistence.BookingAttemptRepository;
import com.ticketflow.bookingservice.persistence.EventBookingGuard;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "booking.event-cancellation.enabled=false",
                "booking.payment-listener.enabled=false",
                "booking.confirmation-publisher.enabled=false",
                "booking.release-retry.enabled=false"
        }
)
class EventCancellationConcurrencyTest {

    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:17");

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry) {
        POSTGRES.start();

        org.flywaydb.core.Flyway.configure()
                .dataSource(
                        POSTGRES.getJdbcUrl(),
                        POSTGRES.getUsername(),
                        POSTGRES.getPassword()
                )
                .locations("classpath:db/migration")
                .load()
                .migrate();

        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name",
                () -> "org.postgresql.Driver");

        registry.add("spring.jpa.database-platform",
                () -> "org.hibernate.dialect.PostgreSQLDialect");

        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");
    }

    @AfterAll
    static void stopDatabase() {
        POSTGRES.stop();
    }

    @Autowired
    private BookingRepository bookings;

    @Autowired
    private BookingAttemptRepository attempts;

    @Autowired
    private BookingIdempotency idempotency;

    @Autowired
    private EventBookingGuard guard;

    @Autowired
    private EventCancellationService cancellations;

    @Autowired
    private BookingConfirmationService confirmation;

    @Autowired
    private PlatformTransactionManager manager;

    @Autowired
    private JdbcTemplate jdbc;

    private final ExecutorService executor =
            Executors.newFixedThreadPool(2);

    private final CountDownLatch releaseFirst =
            new CountDownLatch(1);

    private final CompletableFuture<Integer> firstPid =
            new CompletableFuture<>();

    private final UUID eventId = UUID.randomUUID();
    private final UUID cancellationId = UUID.randomUUID();

    private final Instant now =
            Instant.parse("2030-06-01T10:00:00Z");

    @AfterEach
    void stopThreads() throws Exception {
        releaseFirst.countDown();
        executor.shutdown();

        if (!executor.awaitTermination(20, TimeUnit.SECONDS)) {
            executor.shutdownNow();
        }
    }

    private <T> Future<T> holdTransaction(Supplier<T> operation) {
        return executor.submit(() ->
                new TransactionTemplate(manager).execute(status -> {
                    T result = operation.get();
                    holdCurrentTransaction();
                    return result;
                })
        );
    }

    private void holdCurrentTransaction() {
        firstPid.complete(jdbc.queryForObject(
                "SELECT pg_backend_pid()", Integer.class
        ));

        try {
            if (!releaseFirst.await(20, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Transaction timed out");
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(error);
        }
    }

    private void awaitBlockedTransaction() throws Exception {
        int blocker = firstPid.get(10, TimeUnit.SECONDS);

        long deadline = System.nanoTime()
                + Duration.ofSeconds(8).toNanos();

        while (System.nanoTime() < deadline) {
            boolean blocked = Boolean.TRUE.equals(
                    jdbc.queryForObject("""
                            SELECT EXISTS (
                                SELECT 1
                                FROM pg_stat_activity
                                WHERE datname = current_database()
                                  AND ? = ANY(pg_blocking_pids(pid))
                            )
                            """, Boolean.class, blocker)
            );

            if (blocked) {
                return;
            }

            Thread.sleep(50);
        }

        fail("Second transaction did not wait for the event lock");
    }

    private boolean registerCancellation() {
        return cancellations.register(
                cancellationId, eventId, "concurrent-saga", now
        );
    }

    private BookingPricing.Quote quote(UUID tierId) {
        return new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(
                        tierId, 2, new BigDecimal("150.00")
                )),
                new BigDecimal("300.00"),
                "MAD"
        );
    }

    private UUID createPendingBooking() {
        return createPendingBooking(eventId);
    }

    private UUID createPendingBooking(UUID eventId) {
        UUID bookingId = UUID.randomUUID();

        bookings.saveAndFlush(new Booking(
                bookingId,
                UUID.randomUUID(),
                eventId,
                "race-" + bookingId,
                quote(UUID.randomUUID()),
                now,
                now.plusSeconds(900)
        ));

        return bookingId;
    }

    private BookingCreationService creationService(
            BookingCapacity capacity,
            CreateBookingRequest request
    ) {
        var pricing = mock(BookingPricing.class);

        when(pricing.calculate(eq(request), any()))
                .thenReturn(quote(
                        request.lines().getFirst().ticketTierId()
                ));

        return new BookingCreationService(
                attempts,
                bookings,
                idempotency,
                mock(BookingCreationRules.class),
                mock(BookingEventCatalog.class),
                pricing,
                capacity,
                mock(BookingCustomerEligibility.class),
                Duration.ofMinutes(15),
                manager,
                guard
        );
    }

    private CreateBookingRequest request() {
        return new CreateBookingRequest(
                eventId,
                List.of(new CreateBookingRequest.Line(
                        UUID.randomUUID(), 2
                ))
        );
    }

    @Test
    void cancellationWinningRacePreventsNewBooking() throws Exception {
        var request = request();
        var capacity = mock(BookingCapacity.class);

        var creation = creationService(capacity, request);

        UUID customerId = UUID.randomUUID();

        var first = holdTransaction(this::registerCancellation);

        firstPid.get(10, TimeUnit.SECONDS);

        var second = executor.submit(() ->
                assertThrows(
                        BookingCreationRules.Violation.class,
                        () -> creation.create(
                                customerId, "cancel-first", request
                        )
                )
        );

        awaitBlockedTransaction();

        releaseFirst.countDown();

        assertTrue(first.get(10, TimeUnit.SECONDS));

        assertEquals(
                "EVENT_NOT_BOOKABLE",
                second.get(10, TimeUnit.SECONDS).code()
        );

        verifyNoInteractions(capacity);

        assertEquals(0L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking
                WHERE event_id = ?
                """, Long.class, eventId));
    }

    @Test
    void bookingWinningRaceIsIncludedInCancellation() throws Exception {
        var request = request();
        var capacity = mock(BookingCapacity.class);

        doAnswer(invocation -> {
            holdCurrentTransaction();
            return null;
        }).when(capacity).reserve(any(UUID.class), eq(request));

        var creation = creationService(capacity, request);

        var first = executor.submit(() ->
                creation.create(
                        UUID.randomUUID(),
                        "creation-first",
                        request
                )
        );

        firstPid.get(10, TimeUnit.SECONDS);

        var second = executor.submit(this::registerCancellation);

        awaitBlockedTransaction();

        releaseFirst.countDown();

        var created = first.get(10, TimeUnit.SECONDS);

        assertTrue(created.created());
        assertTrue(second.get(10, TimeUnit.SECONDS));

        UUID bookingId = created.booking().getId();

        assertTrue(cancellations.cancelBooking(
                cancellationId,
                eventId,
                bookingId,
                Instant.now()
        ));

        assertEquals("CANCELLED", bookings.findById(bookingId)
                .orElseThrow().getStatus());
    }

    @Test
    void cancellationWinningPaymentRaceProducesLatePayment()
            throws Exception {

        UUID bookingId = createPendingBooking();
        UUID paymentId = UUID.randomUUID();

        var first = holdTransaction(() -> {
            assertTrue(registerCancellation());

            return cancellations.cancelBooking(
                    cancellationId, eventId,
                    bookingId, now.plusSeconds(10)
            );
        });

        firstPid.get(10, TimeUnit.SECONDS);

        var second = executor.submit(() ->
                confirmation.processPayment(
                        bookingId,
                        paymentId.toString(),
                        now.plusSeconds(20),
                        "77777777-7777-4777-8777-777777777777"
                )
        );

        awaitBlockedTransaction();

        releaseFirst.countDown();

        assertTrue(first.get(10, TimeUnit.SECONDS));

        assertEquals(
                BookingConfirmationService.PaymentResult.REVIEW_REQUIRED,
                second.get(10, TimeUnit.SECONDS)
        );

        assertEquals("CANCELLED", bookings.findById(bookingId)
                .orElseThrow().getStatus());

        assertEquals("LATE_PAYMENT", jdbc.queryForObject("""
                SELECT reason
                FROM booking_payment_review
                WHERE booking_id = ?
                """, String.class, bookingId));

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_event_cancellation_refund
                WHERE cancellation_id = ?
                  AND booking_id = ?
                """, Long.class, cancellationId, bookingId));
    }

    @Test
    void paymentWinningRacePreservesRecipientAndRefund()
            throws Exception {

        UUID bookingId = createPendingBooking();
        UUID paymentId = UUID.randomUUID();

        var first = holdTransaction(() ->
                confirmation.processPayment(
                        bookingId,
                        paymentId.toString(),
                        now.plusSeconds(10),
                        "88888888-8888-4888-8888-888888888888"
                )
        );

        firstPid.get(10, TimeUnit.SECONDS);

        var second = executor.submit(this::registerCancellation);

        awaitBlockedTransaction();

        releaseFirst.countDown();

        assertEquals(
                BookingConfirmationService.PaymentResult.CONFIRMED,
                first.get(10, TimeUnit.SECONDS)
        );

        assertTrue(second.get(10, TimeUnit.SECONDS));

        assertTrue(cancellations.cancelBooking(
                cancellationId,
                eventId,
                bookingId,
                now.plusSeconds(20)
        ));

        assertEquals("CANCELLED", bookings.findById(bookingId)
                .orElseThrow().getStatus());

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_event_cancellation_recipient
                WHERE cancellation_id = ?
                  AND booking_id = ?
                """, Long.class, cancellationId, bookingId));

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_event_cancellation_refund
                WHERE cancellation_id = ?
                  AND booking_id = ?
                  AND payment_reference = ?
                """, Long.class, cancellationId,
                bookingId, paymentId.toString()));
    }


    @Test
    void samePaymentCannotConfirmTwoBookings() {

        UUID firstBooking = createPendingBooking();
        UUID secondBooking = createPendingBooking(UUID.randomUUID());
        String payment = UUID.randomUUID().toString();

        assertEquals(
                BookingConfirmationService.PaymentResult.CONFIRMED,
                confirmation.processPayment(
                        firstBooking, payment, now.plusSeconds(10)
                )
        );

        assertEquals(
                BookingConfirmationService.PaymentResult.DUPLICATE,
                confirmation.processPayment(
                        firstBooking, payment, now.plusSeconds(20)
                )
        );

        for (int i = 0; i < 2; i++) {
            assertEquals(
                    BookingConfirmationService.PaymentResult.REVIEW_REQUIRED,
                    confirmation.processPayment(
                            secondBooking, payment, now.plusSeconds(30)
                    )
            );
        }

        assertEquals("CONFIRMED",
                bookings.findById(firstBooking).orElseThrow().getStatus());

        assertEquals("PENDING_PAYMENT",
                bookings.findById(secondBooking).orElseThrow().getStatus());

        assertEquals(firstBooking, jdbc.queryForObject("""
                SELECT booking_id
                FROM booking_payment_owner
                WHERE payment_reference = ?
                """, UUID.class, payment));

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_payment_review
                WHERE booking_id = ?
                  AND payment_reference = ?
                  AND reason = 'PAYMENT_ALREADY_ASSIGNED'
                """, Long.class, secondBooking, payment));

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_outbox
                WHERE booking_id IN (?, ?)
                  AND event_type = 'BookingConfirmed'
                """, Long.class, firstBooking, secondBooking));
    }

    @Test
    void concurrentPaymentsAcrossEventsHaveOneOwner()
            throws Exception {

        UUID firstBooking = createPendingBooking();
        UUID secondBooking = createPendingBooking(UUID.randomUUID());
        String payment = UUID.randomUUID().toString();

        var first = holdTransaction(() ->
                confirmation.processPayment(
                        firstBooking, payment, now.plusSeconds(10)
                )
        );

        firstPid.get(10, TimeUnit.SECONDS);

        var second = executor.submit(() ->
                confirmation.processPayment(
                        secondBooking, payment, now.plusSeconds(20)
                )
        );

        awaitBlockedTransaction();
        releaseFirst.countDown();

        assertEquals(
                BookingConfirmationService.PaymentResult.CONFIRMED,
                first.get(10, TimeUnit.SECONDS)
        );

        assertEquals(
                BookingConfirmationService.PaymentResult.REVIEW_REQUIRED,
                second.get(10, TimeUnit.SECONDS)
        );

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking
                WHERE payment_reference = ?
                  AND status = 'CONFIRMED'
                """, Long.class, payment));

        assertEquals(firstBooking, jdbc.queryForObject("""
                SELECT booking_id
                FROM booking_payment_owner
                WHERE payment_reference = ?
                """, UUID.class, payment));

        assertEquals("PENDING_PAYMENT",
                bookings.findById(secondBooking).orElseThrow().getStatus());

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_outbox
                WHERE booking_id IN (?, ?)
                  AND event_type = 'BookingConfirmed'
                """, Long.class, firstBooking, secondBooking));
    }

    @Test
    void paymentOwnedByAnotherBookingDoesNotTriggerRefund() {

        UUID firstBooking = createPendingBooking(UUID.randomUUID());
        UUID cancelledBooking = createPendingBooking();
        String payment = UUID.randomUUID().toString();

        assertEquals(
                BookingConfirmationService.PaymentResult.CONFIRMED,
                confirmation.processPayment(
                        firstBooking, payment, now.plusSeconds(10)
                )
        );

        assertTrue(registerCancellation());

        assertTrue(cancellations.cancelBooking(
                cancellationId, eventId,
                cancelledBooking, now.plusSeconds(20)
        ));

        assertEquals(
                BookingConfirmationService.PaymentResult.REVIEW_REQUIRED,
                confirmation.processPayment(
                        cancelledBooking, payment, now.plusSeconds(30)
                )
        );

        assertEquals(0L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_event_cancellation_refund
                WHERE booking_id = ?
                  AND payment_reference = ?
                """, Long.class, cancelledBooking, payment));

        assertEquals("PAYMENT_ALREADY_ASSIGNED",
                jdbc.queryForObject("""
                        SELECT reason
                        FROM booking_payment_review
                        WHERE booking_id = ?
                          AND payment_reference = ?
                        """, String.class, cancelledBooking, payment));
    }

    @Test
    void latePaymentCannotBeReassignedToAnotherBooking() {

        UUID cancelledBooking = createPendingBooking();
        UUID secondBooking = createPendingBooking(UUID.randomUUID());
        String payment = UUID.randomUUID().toString();

        assertTrue(registerCancellation());

        assertTrue(cancellations.cancelBooking(
                cancellationId, eventId,
                cancelledBooking, now.plusSeconds(10)
        ));

        assertEquals(
                BookingConfirmationService.PaymentResult.REVIEW_REQUIRED,
                confirmation.processPayment(
                        cancelledBooking, payment, now.plusSeconds(20)
                )
        );

        assertEquals(
                BookingConfirmationService.PaymentResult.REVIEW_REQUIRED,
                confirmation.processPayment(
                        secondBooking, payment, now.plusSeconds(30)
                )
        );

        assertEquals(cancelledBooking, jdbc.queryForObject("""
                SELECT booking_id
                FROM booking_payment_owner
                WHERE payment_reference = ?
                """, UUID.class, payment));

        assertEquals("PENDING_PAYMENT",
                bookings.findById(secondBooking).orElseThrow().getStatus());

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_event_cancellation_refund
                WHERE booking_id = ?
                  AND payment_reference = ?
                """, Long.class, cancelledBooking, payment));
    }

    @Test
    void databaseRejectsDuplicatePaymentReference() {

        UUID firstBooking = createPendingBooking();
        UUID secondBooking = createPendingBooking(UUID.randomUUID());
        String payment = UUID.randomUUID().toString();

        assertEquals(
                BookingConfirmationService.PaymentResult.CONFIRMED,
                confirmation.processPayment(
                        firstBooking, payment, now.plusSeconds(10)
                )
        );

        assertThrows(
                org.springframework.dao.DataIntegrityViolationException.class,
                () -> jdbc.update("""
                        UPDATE booking
                        SET payment_reference = ?
                        WHERE id = ?
                        """, payment, secondBooking)
        );

        assertNull(bookings.findById(secondBooking)
                .orElseThrow().getPaymentReference());
    }

}
