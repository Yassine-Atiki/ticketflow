package com.ticketflow.bookingservice.persistence;

import com.ticketflow.bookingservice.client.EventCapacityClient;
import com.ticketflow.bookingservice.client.EventCatalogClient;
import feign.FeignException;
import feign.Request;
import org.springframework.http.ResponseEntity;
import com.ticketflow.bookingservice.dto.CreateBookingRequest;
import com.ticketflow.bookingservice.service.BookingCapacity;
import com.ticketflow.bookingservice.service.BookingCreationRules;
import com.ticketflow.bookingservice.service.BookingCreationService;
import com.ticketflow.bookingservice.service.BookingEventCatalog;
import com.ticketflow.bookingservice.service.BookingIdempotency;
import com.ticketflow.bookingservice.service.BookingPricing;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;
import com.ticketflow.bookingservice.service.BookingReleaseScheduler;
import org.springframework.data.domain.PageRequest;
import com.ticketflow.bookingservice.web.BookingQueryController;
import com.ticketflow.bookingservice.web.BookingCancellationController;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import org.springframework.data.domain.Sort;
import com.ticketflow.bookingservice.service.BookingExpirationService;
import com.ticketflow.bookingservice.service.BookingExpirationScheduler;
import com.ticketflow.bookingservice.service.BookingConfirmationService;
import com.ticketflow.bookingservice.service.PaymentSucceededListener;
import com.ticketflow.bookingservice.service.PaymentRefundResultListener;
import com.ticketflow.bookingservice.service.PaymentRefundResultService;
import org.apache.kafka.clients.consumer.ConsumerRecord;

import com.ticketflow.bookingservice.service.BookingConfirmedPublisher;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketflow.bookingservice.service.BookingCustomerEligibility;
import static org.mockito.Mockito.mock;

import static org.junit.jupiter.api.Assumptions.assumeTrue;


import java.util.concurrent.CompletableFuture;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ticketflow.bookingservice.web.BookingController;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import com.ticketflow.bookingservice.service.BookingCancellationService;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Transactional
class BookingRepositoryTest {

    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:17");

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry) {
        POSTGRES.start();
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");
    }

    @AfterAll
    static void stopDatabase() {
        POSTGRES.stop();
    }

    @Autowired
    private BookingRepository repository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private BookingIdempotency idempotency;

    @Autowired
    private BookingAttemptRepository attemptRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private BookingExpirationService expiration;

    @Autowired
    private BookingConfirmationService confirmation;

    @Autowired
    private BookingCancellationService cancellation;

    @Test
    void enregistreEtRelitUneReservationAvecSaLigne() {
        var bookingId = UUID.randomUUID();
        var ticketTierId = UUID.randomUUID();
        var unitPrice = new BigDecimal("150.00");
        var createdAt = Instant.parse("2026-12-05T20:00:00Z");
        var expiresAt = createdAt.plus(15, ChronoUnit.MINUTES);

        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(ticketTierId, 2, unitPrice)),
                new BigDecimal("300.00"),
                "MAD"
        );

        var booking = new Booking(
                bookingId, UUID.randomUUID(), UUID.randomUUID(),
                "test-persistance-001", quote, createdAt, expiresAt
        );

        repository.saveAndFlush(booking);
        entityManager.clear();

        var saved = repository.findById(bookingId).orElseThrow();

        assertEquals("PENDING_PAYMENT", saved.getStatus());
        assertEquals(new BigDecimal("300.00"), saved.getTotalAmount());
        assertEquals("MAD", saved.getCurrency());
        assertEquals(expiresAt, saved.getExpiresAt());
        assertEquals(1, saved.getLines().size());

        var line = saved.getLines().getFirst();
        assertEquals(ticketTierId, line.getTicketTierId());
        assertEquals(2, line.getQuantity());
        assertEquals(unitPrice, line.getUnitPriceSnapshot());
    }

    @Test
    void distingueLeRejeuLeConflitEtUnAutreClient() {
        var bookingId = UUID.randomUUID();
        var customerId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        var ticketTierId = UUID.randomUUID();
        var key = "test-rejeu-001";
        var createdAt = Instant.parse("2026-12-05T20:00:00Z");

        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(
                        ticketTierId, 2, new BigDecimal("150.00")
                )),
                new BigDecimal("300.00"),
                "MAD"
        );

        repository.saveAndFlush(new Booking(
                bookingId, customerId, eventId, key, quote,
                createdAt, createdAt.plus(15, ChronoUnit.MINUTES)
        ));
        entityManager.clear();

        var sameRequest = new CreateBookingRequest(
                eventId, List.of(new CreateBookingRequest.Line(ticketTierId, 2))
        );
        var changedRequest = new CreateBookingRequest(
                eventId, List.of(new CreateBookingRequest.Line(ticketTierId, 3))
        );

        assertEquals(
                bookingId,
                idempotency.findReplay(customerId, key, sameRequest).orElseThrow().getId()
        );

        var conflict = assertThrows(
                BookingCreationRules.Violation.class,
                () -> idempotency.findReplay(customerId, key, changedRequest)
        );
        assertEquals("IDEMPOTENCY_CONFLICT", conflict.code());
        assertTrue(idempotency.findReplay(UUID.randomUUID(), key, sameRequest).isEmpty());
    }

    @Test
    void conserveLaReferenceEtLEmpreinteInitialesPourLaMemeCle() {
        var customerId = UUID.randomUUID();
        var key = "test-tentative-001";
        var originalFingerprint = "a".repeat(64);
        var changedFingerprint = "b".repeat(64);

        var first = attemptRepository.getOrCreate(customerId, key, originalFingerprint);
        var replay = attemptRepository.getOrCreate(customerId, key, originalFingerprint);
        var changed = attemptRepository.getOrCreate(customerId, key, changedFingerprint);
        var otherCustomer = attemptRepository.getOrCreate(
                UUID.randomUUID(), key, originalFingerprint
        );

        assertEquals(first, replay);
        assertEquals(first, changed);
        assertEquals(originalFingerprint, changed.requestFingerprint());
        assertNotEquals(first.bookingId(), otherCustomer.bookingId());
    }

    @Test
    void creeUneReservationPuisLaRejoueSansNouvelleRetenue() {
        var customerId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        var tierId = UUID.randomUUID();
        var key = "test-creation-" + UUID.randomUUID();
        var unitPrice = new BigDecimal("150.00");
        var reservationCalls = new AtomicInteger();

        var request = new CreateBookingRequest(
                eventId, List.of(new CreateBookingRequest.Line(tierId, 2))
        );

        EventCapacityClient eventCapacity = new EventCapacityClient() {
            @Override
            public CapacityResponse reserve(UUID requestedEventId, CapacityRequest hold) {
                reservationCalls.incrementAndGet();
                assertEquals(eventId, requestedEventId);
                assertEquals(List.of(new CapacityLine(tierId, 2)), hold.lines());

                return new CapacityResponse(
                        hold.bookingId(), requestedEventId, "RESERVED",
                        List.of(new ReservedLine(tierId, 2, 8))
                );
            }

            @Override
            public ResponseEntity<CapacityResponse> release(UUID requestedEventId, UUID bookingId) {
                throw new AssertionError("Une création réussie ne doit pas libérer les places.");
            }
        };

        var creation = creationService(eventId, tierId, unitPrice, eventCapacity);

        var first = creation.create(customerId, key, request);
        var replay = creation.create(customerId, key, request);

        assertTrue(first.created());
        assertFalse(replay.created());
        assertEquals(first.booking().getId(), replay.booking().getId());
        assertEquals(1, reservationCalls.get());

        entityManager.clear();
        var saved = repository.findById(first.booking().getId()).orElseThrow();

        assertEquals("PENDING_PAYMENT", saved.getStatus());
        assertEquals(new BigDecimal("300.00"), saved.getTotalAmount());
        assertEquals(1, saved.getLines().size());
        assertEquals(unitPrice, saved.getLines().getFirst().getUnitPriceSnapshot());
        assertEquals(
                Duration.ofMinutes(15),
                Duration.between(saved.getCreatedAt(), saved.getExpiresAt())
        );

        var storedJson = jdbc.queryForObject("""
        SELECT payload::text
        FROM booking_outbox
        WHERE booking_id = ?
          AND event_type = 'BookingCreated'
          AND published_at IS NULL
        """, String.class, saved.getId());

        var message = objectMapper.readTree(storedJson);

        assertEquals("BookingCreated", message.path("eventType").asString());
        assertEquals(
                UUID.fromString(message.path("aggregateId").asString()),
                UUID.fromString(message.path("correlationId").asString())
        );
        assertEquals(saved.getId().toString(), message.path("aggregateId").asString());
        assertEquals("PENDING_PAYMENT", message.path("payload").path("status").asString());

        // Les créations d'autres tests peuvent avoir validé leur propre transaction.
        // Cette mise à jour est annulée avec la transaction de ce test.
        jdbc.update("""
                UPDATE booking_outbox
                SET published_at = CURRENT_TIMESTAMP
                WHERE event_type = 'BookingCreated'
                  AND published_at IS NULL
                  AND booking_id <> ?
                """, saved.getId());

        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        String createdTopic = "booking.created";
        String kafkaKey = saved.getId().toString();

        when(kafka.send(createdTopic, kafkaKey, storedJson))
                .thenReturn(CompletableFuture.completedFuture(null));

        var publisher = new BookingConfirmedPublisher(
                jdbc, kafka, "booking.confirmed", "booking.expired", createdTopic, "booking.cancelled"
        );

        publisher.publishNextCreated();
        publisher.publishNextCreated();

        verify(kafka, times(1)).send(createdTopic, kafkaKey, storedJson);
        assertEquals(Boolean.TRUE, jdbc.queryForObject("""
                SELECT published_at IS NOT NULL
                FROM booking_outbox
                WHERE booking_id = ? AND event_type = 'BookingCreated'
                """, Boolean.class, saved.getId()));
    }

    @Test
    void reutiliseLeMemeBookingIdApresUneConfirmationManquante() {
        var customerId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        var tierId = UUID.randomUUID();
        var key = "test-confirmation-manquante-" + UUID.randomUUID();
        var unitPrice = new BigDecimal("150.00");
        var heldBookingId = new AtomicReference<UUID>();
        var reservationCalls = new AtomicInteger();

        var request = new CreateBookingRequest(
                eventId, List.of(new CreateBookingRequest.Line(tierId, 2))
        );

        EventCapacityClient eventCapacity = new EventCapacityClient() {
            @Override
            public CapacityResponse reserve(UUID requestedEventId, CapacityRequest hold) {
                assertEquals(eventId, requestedEventId);
                assertEquals(List.of(new CapacityLine(tierId, 2)), hold.lines());
                reservationCalls.incrementAndGet();

                if (heldBookingId.compareAndSet(null, hold.bookingId())) {
                    return null;
                }

                assertEquals(heldBookingId.get(), hold.bookingId());

                return new CapacityResponse(
                        hold.bookingId(), requestedEventId, "RESERVED",
                        List.of(new ReservedLine(tierId, 2, 8))
                );
            }

            @Override
            public ResponseEntity<CapacityResponse> release(UUID requestedEventId, UUID bookingId) {
                throw new AssertionError("La retenue doit rester disponible pour le rejeu.");
            }
        };

        var creation = creationService(eventId, tierId, unitPrice, eventCapacity);

        var error = assertThrows(
                BookingCreationRules.Violation.class,
                () -> creation.create(customerId, key, request)
        );

        assertEquals("DEPENDENCY_UNAVAILABLE", error.code());
        assertNotNull(heldBookingId.get());
        assertTrue(repository.findById(heldBookingId.get()).isEmpty());

        var retry = creation.create(customerId, key, request);

        assertTrue(retry.created());
        assertEquals(heldBookingId.get(), retry.booking().getId());
        assertEquals(2, reservationCalls.get());
        assertEquals(
                "PENDING_PAYMENT",
                repository.findById(retry.booking().getId()).orElseThrow().getStatus()
        );
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void annuleLEcritureEtSuitLaLiberationSiPostgresRefuseLaReservation(
            boolean releaseSucceeds
    ) {
        var customerId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        var tierId = UUID.randomUUID();
        var key = "test-echec-ecriture-" + UUID.randomUUID();
        var excessivePrice = new BigDecimal("10000000000.00");
        var heldBookingId = new AtomicReference<UUID>();
        var releaseCalls = new AtomicInteger();

        var request = new CreateBookingRequest(
                eventId, List.of(new CreateBookingRequest.Line(tierId, 1))
        );

        EventCapacityClient eventCapacity = new EventCapacityClient() {
            @Override
            public CapacityResponse reserve(UUID requestedEventId, CapacityRequest hold) {
                assertEquals(eventId, requestedEventId);
                assertEquals(List.of(new CapacityLine(tierId, 1)), hold.lines());
                heldBookingId.set(hold.bookingId());

                return new CapacityResponse(
                        hold.bookingId(), requestedEventId, "RESERVED",
                        List.of(new ReservedLine(tierId, 1, 8))
                );
            }

            @Override
            public ResponseEntity<CapacityResponse> release(UUID requestedEventId, UUID bookingId) {
                assertEquals(eventId, requestedEventId);
                assertEquals(heldBookingId.get(), bookingId);

                int callNumber = releaseCalls.incrementAndGet();
                if (!releaseSucceeds && callNumber == 1) {
                    return null;
                }

                return ResponseEntity.ok(new CapacityResponse(
                        bookingId, requestedEventId, "RELEASED",
                        List.of(new ReservedLine(tierId, 1, 9))
                ));
            }
        };

        var creation = creationService(eventId, tierId, excessivePrice, eventCapacity);

        assertThrows(
                DataIntegrityViolationException.class,
                () -> creation.create(customerId, key, request)
        );

        var bookingId = heldBookingId.get();
        assertNotNull(bookingId, "Event doit avoir confirmé la retenue.");
        assertTrue(repository.findById(bookingId).isEmpty());
        assertEquals(1, releaseCalls.get());
        assertTrue(attemptRepository.isReleaseRequested(bookingId));

        Boolean releaseConfirmed = jdbc.queryForObject("""
            SELECT released_at IS NOT NULL
            FROM booking_attempt
            WHERE booking_id = ?
            """, Boolean.class, bookingId);

        assertEquals(Boolean.valueOf(releaseSucceeds), releaseConfirmed);

        var replayError = assertThrows(
                BookingCreationRules.Violation.class,
                () -> creation.create(customerId, key, request)
        );
        assertEquals("IDEMPOTENCY_CONFLICT", replayError.code());
        assertEquals(1, releaseCalls.get());

        var scheduler = new BookingReleaseScheduler(attemptRepository, creation);
        scheduler.retryPendingReleases();

        Boolean confirmedAfterRetry = jdbc.queryForObject("""
            SELECT released_at IS NOT NULL
            FROM booking_attempt
            WHERE booking_id = ?
            """, Boolean.class, bookingId);

        assertEquals(Boolean.TRUE, confirmedAfterRetry);

        assertEquals(releaseSucceeds ? 1 : 2, releaseCalls.get());
        scheduler.retryPendingReleases();
        assertEquals(releaseSucceeds ? 1 : 2, releaseCalls.get());
    }

    @Test
    void clotureDefinitivementUneTentativeDejaLibereeCoteEvent() {
        var customerId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        var tierId = UUID.randomUUID();
        var key = "test-refus-definitif-" + UUID.randomUUID();
        var unitPrice = new BigDecimal("150.00");
        var heldBookingId = new AtomicReference<UUID>();
        var reservationCalls = new AtomicInteger();
        var releaseCallsForAttempt = new AtomicInteger();

        var request = new CreateBookingRequest(
                eventId, List.of(new CreateBookingRequest.Line(tierId, 2))
        );

        EventCapacityClient eventCapacity = new EventCapacityClient() {
            @Override
            public CapacityResponse reserve(UUID requestedEventId, CapacityRequest hold) {
                assertEquals(eventId, requestedEventId);
                reservationCalls.incrementAndGet();
                heldBookingId.set(hold.bookingId());

                throw new FeignException.Conflict(
                        "Event a refuse la retenue",
                        Request.create(
                                Request.HttpMethod.POST,
                                "http://event-service/reservations",
                                Map.of(),
                                null,
                                StandardCharsets.UTF_8
                        ),
                        "{\"code\":\"RESERVATION_ALREADY_RELEASED\"}"
                                .getBytes(StandardCharsets.UTF_8),
                        Map.of()
                );
            }

            @Override
            public ResponseEntity<CapacityResponse> release(
                    UUID requestedEventId, UUID bookingId
            ) {
                if (heldBookingId.get() != null
                        && bookingId.equals(heldBookingId.get())) {
                    releaseCallsForAttempt.incrementAndGet();
                    throw new AssertionError(
                            "Aucune liberation ne doit etre tentee pour une "
                                    + "tentative definitivement cloturee."
                    );
                }

                return ResponseEntity.noContent().build();
            }
        };

        var creation = creationService(eventId, tierId, unitPrice, eventCapacity);

        var refusal = assertThrows(
                BookingCreationRules.Violation.class,
                () -> creation.create(customerId, key, request)
        );
        assertEquals("RESERVATION_ALREADY_RELEASED", refusal.code());

        var bookingId = heldBookingId.get();
        assertNotNull(bookingId, "Event doit avoir ete sollicite pour la retenue.");
        assertTrue(repository.findById(bookingId).isEmpty());

        assertEquals(Boolean.TRUE, jdbc.queryForObject("""
            SELECT release_event_id IS NOT NULL AND released_at IS NOT NULL
            FROM booking_attempt
            WHERE booking_id = ?
            """, Boolean.class, bookingId));
        assertEquals(eventId, jdbc.queryForObject("""
            SELECT release_event_id
            FROM booking_attempt
            WHERE booking_id = ?
            """, UUID.class, bookingId));

        var replay = assertThrows(
                BookingCreationRules.Violation.class,
                () -> creation.create(customerId, key, request)
        );
        assertEquals("IDEMPOTENCY_CONFLICT", replay.code());
        assertEquals(1, reservationCalls.get());

        var scheduler = new BookingReleaseScheduler(attemptRepository, creation);
        scheduler.retryPendingReleases();
        scheduler.retryPendingReleases();

        assertEquals(0, releaseCallsForAttempt.get());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void conserveLaLiberationCompensatoireApresUnRefusDeStock() {
        var customerId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        var tierId = UUID.randomUUID();
        var key = "test-refus-stock-" + UUID.randomUUID();
        var unitPrice = new BigDecimal("150.00");
        var heldBookingId = new AtomicReference<UUID>();
        var reservationCalls = new AtomicInteger();
        var releaseCallsForAttempt = new AtomicInteger();

        var request = new CreateBookingRequest(
                eventId, List.of(new CreateBookingRequest.Line(tierId, 2))
        );

        EventCapacityClient eventCapacity = new EventCapacityClient() {
            @Override
            public CapacityResponse reserve(UUID requestedEventId, CapacityRequest hold) {
                assertEquals(eventId, requestedEventId);
                reservationCalls.incrementAndGet();
                heldBookingId.set(hold.bookingId());

                throw new FeignException.Conflict(
                        "Event a refuse la retenue",
                        Request.create(
                                Request.HttpMethod.POST,
                                "http://event-service/reservations",
                                Map.of(),
                                null,
                                StandardCharsets.UTF_8
                        ),
                        "{\"code\":\"INSUFFICIENT_CAPACITY\"}"
                                .getBytes(StandardCharsets.UTF_8),
                        Map.of()
                );
            }

            @Override
            public ResponseEntity<CapacityResponse> release(
                    UUID requestedEventId, UUID bookingId
            ) {
                if (bookingId.equals(heldBookingId.get())) {
                    releaseCallsForAttempt.incrementAndGet();
                }

                return ResponseEntity.noContent().build();
            }
        };

        var creation = creationService(eventId, tierId, unitPrice, eventCapacity);

        var refusal = assertThrows(
                BookingCreationRules.Violation.class,
                () -> creation.create(customerId, key, request)
        );
        assertEquals("INSUFFICIENT_CAPACITY", refusal.code());

        var bookingId = heldBookingId.get();
        assertNotNull(bookingId);
        assertTrue(repository.findById(bookingId).isEmpty());

        // Aucune cloture prematuree : la liberation compensatoire reste possible.
        assertEquals(Boolean.FALSE, jdbc.queryForObject("""
            SELECT release_event_id IS NOT NULL OR released_at IS NOT NULL
            FROM booking_attempt
            WHERE booking_id = ?
            """, Boolean.class, bookingId));

        // Le rejeu de la meme cle peut tenter a nouveau la retenue.
        var retry = assertThrows(
                BookingCreationRules.Violation.class,
                () -> creation.create(customerId, key, request)
        );
        assertEquals("INSUFFICIENT_CAPACITY", retry.code());
        assertEquals(2, reservationCalls.get());

        jdbc.update("""
            UPDATE booking_attempt
            SET created_at = CURRENT_TIMESTAMP - INTERVAL '2 minutes'
            WHERE booking_id = ?
            """, bookingId);

        var scheduler = new BookingReleaseScheduler(attemptRepository, creation);
        scheduler.retryPendingReleases();

        assertEquals(1, releaseCallsForAttempt.get());
        assertEquals(Boolean.TRUE, jdbc.queryForObject("""
            SELECT released_at IS NOT NULL
            FROM booking_attempt
            WHERE booking_id = ?
            """, Boolean.class, bookingId));

        scheduler.retryPendingReleases();
        assertEquals(1, releaseCallsForAttempt.get());

        var replay = assertThrows(
                BookingCreationRules.Violation.class,
                () -> creation.create(customerId, key, request)
        );
        assertEquals("IDEMPOTENCY_CONFLICT", replay.code());
        assertEquals(2, reservationCalls.get());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void neCloturePasUneTentativeDontLaReservationExiste() throws Exception {
        var customerId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        var tierId = UUID.randomUUID();
        var key = "test-cloture-concurrente-" + UUID.randomUUID();
        var unitPrice = new BigDecimal("150.00");
        var held = new AtomicReference<UUID>();
        var reservationCalls = new AtomicInteger();
        var refusalEntered = new CountDownLatch(1);
        var allowRefusal = new CountDownLatch(1);

        var request = new CreateBookingRequest(
                eventId, List.of(new CreateBookingRequest.Line(tierId, 2))
        );

        EventCapacityClient eventCapacity = new EventCapacityClient() {
            @Override
            public CapacityResponse reserve(UUID requestedEventId, CapacityRequest hold) {
                assertEquals(eventId, requestedEventId);
                reservationCalls.incrementAndGet();

                if (held.compareAndSet(null, hold.bookingId())) {
                    refusalEntered.countDown();

                    try {
                        assertTrue(allowRefusal.await(10, TimeUnit.SECONDS),
                                "Le test doit debloquer le refus d'Event.");
                    } catch (InterruptedException error) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError("Attente interrompue.", error);
                    }

                    throw new FeignException.Conflict(
                            "Event a deja libere cette tentative",
                            Request.create(
                                    Request.HttpMethod.POST,
                                    "http://event-service/reservations",
                                    Map.of(),
                                    null,
                                    StandardCharsets.UTF_8
                            ),
                            "{\"code\":\"RESERVATION_ALREADY_RELEASED\"}"
                                    .getBytes(StandardCharsets.UTF_8),
                            Map.of()
                    );
                }

                return new CapacityResponse(
                        hold.bookingId(), requestedEventId, "RESERVED",
                        List.of(new ReservedLine(tierId, 2, 8))
                );
            }

            @Override
            public ResponseEntity<CapacityResponse> release(
                    UUID requestedEventId, UUID bookingId
            ) {
                throw new AssertionError(
                        "Aucune liberation ne doit etre tentee pour une "
                                + "reservation vivante."
                );
            }
        };

        var creation = creationService(eventId, tierId, unitPrice, eventCapacity);
        var executor = Executors.newFixedThreadPool(2);

        try {
            var refused = executor.submit(() -> creation.create(customerId, key, request));

            assertTrue(refusalEntered.await(10, TimeUnit.SECONDS),
                    "La premiere demande doit atteindre Event.");

            var concurrent = executor.submit(() -> creation.create(customerId, key, request));

            allowRefusal.countDown();

            var refusal = assertThrows(
                    java.util.concurrent.ExecutionException.class,
                    () -> refused.get(10, TimeUnit.SECONDS)
            );
            assertTrue(refusal.getCause() instanceof BookingCreationRules.Violation);
            assertEquals("RESERVATION_ALREADY_RELEASED",
                    ((BookingCreationRules.Violation) refusal.getCause()).code());

            boolean bookingCreated;
            try {
                bookingCreated = concurrent.get(10, TimeUnit.SECONDS).created();
            } catch (java.util.concurrent.ExecutionException conflict) {
                assertTrue(conflict.getCause() instanceof BookingCreationRules.Violation);
                assertEquals("IDEMPOTENCY_CONFLICT",
                        ((BookingCreationRules.Violation) conflict.getCause()).code());
                bookingCreated = false;
            }

            var bookingId = held.get();
            assertNotNull(bookingId);
            boolean bookingExists = repository.existsById(bookingId);
            boolean attemptClosed = attemptRepository.isReleaseRequested(bookingId);

            // Invariant de concurrence : une reservation vivante n'est jamais cloturee.
            assertFalse(bookingExists && attemptClosed,
                    "Une tentative avec reservation enregistree ne doit pas etre cloturee.");

            if (bookingExists) {
                assertTrue(bookingCreated);
                assertEquals(Boolean.FALSE, jdbc.queryForObject("""
                    SELECT release_event_id IS NOT NULL OR released_at IS NOT NULL
                    FROM booking_attempt
                    WHERE booking_id = ?
                    """, Boolean.class, bookingId));

                // Le garde-fou SQL doit rester inoperant tant que la reservation existe.
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    attemptRepository.lock(bookingId);
                    attemptRepository.markDefinitivelyClosed(bookingId, eventId);
                });

                assertEquals(Boolean.FALSE, jdbc.queryForObject("""
                    SELECT release_event_id IS NOT NULL OR released_at IS NOT NULL
                    FROM booking_attempt
                    WHERE booking_id = ?
                    """, Boolean.class, bookingId));

                // Issue « réservation d'abord » : la retenue concurrente a eu lieu.
                assertEquals(2, reservationCalls.get());

                var replay = creation.create(customerId, key, request);
                assertFalse(replay.created());
                assertEquals(bookingId, replay.booking().getId());
            } else {
                assertFalse(bookingCreated);
                assertTrue(attemptClosed);

                // Issue « clôture d'abord » : la demande concurrente est
                // refusée avant toute nouvelle retenue.
                assertEquals(1, reservationCalls.get());
            }
        } finally {
            allowRefusal.countDown();
            executor.shutdownNow();
        }
    }


    @Test
    void deuxDemandesSimultaneesAvecLaMemeCleNeRetiennentLesPlacesQuUneFois()
            throws Exception {
        var customerId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        var tierId = UUID.randomUUID();
        var key = "test-concurrence-" + UUID.randomUUID();
        var unitPrice = new BigDecimal("150.00");
        var reservationCalls = new AtomicInteger();

        var firstReachedEvent = new CountDownLatch(1);
        var secondStarted = new CountDownLatch(1);
        var allowEventResponse = new CountDownLatch(1);

        var request = new CreateBookingRequest(
                eventId,
                List.of(new CreateBookingRequest.Line(tierId, 2))
        );

        EventCapacityClient eventCapacity = new EventCapacityClient() {
            @Override
            public CapacityResponse reserve(UUID requestedEventId, CapacityRequest hold) {
                assertEquals(eventId, requestedEventId);
                assertEquals(List.of(new CapacityLine(tierId, 2)), hold.lines());
                reservationCalls.incrementAndGet();
                firstReachedEvent.countDown();

                try {
                    assertTrue(
                            allowEventResponse.await(10, TimeUnit.SECONDS),
                            "Le test doit débloquer la réponse d’Event."
                    );
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError("Attente de la réponse interrompue.", error);
                }

                return new CapacityResponse(
                        hold.bookingId(), requestedEventId, "RESERVED",
                        List.of(new ReservedLine(tierId, 2, 8))
                );
            }

            @Override
            public ResponseEntity<CapacityResponse> release(UUID requestedEventId, UUID bookingId) {
                throw new AssertionError("Une création réussie doit conserver les places.");
            }
        };

        var creation = creationService(eventId, tierId, unitPrice, eventCapacity);
        var executor = Executors.newFixedThreadPool(2);

        try {
            var first = executor.submit(() -> creation.create(customerId, key, request));

            assertTrue(
                    firstReachedEvent.await(10, TimeUnit.SECONDS),
                    "La première demande doit atteindre Event."
            );

            var second = executor.submit(() -> {
                secondStarted.countDown();
                return creation.create(customerId, key, request);
            });

            assertTrue(secondStarted.await(10, TimeUnit.SECONDS));
            allowEventResponse.countDown();

            var created = first.get(10, TimeUnit.SECONDS);
            var replayed = second.get(10, TimeUnit.SECONDS);

            assertTrue(created.created());
            assertFalse(replayed.created());
            assertEquals(created.booking().getId(), replayed.booking().getId());
            assertEquals(1, reservationCalls.get());
        } finally {
            allowEventResponse.countDown();
            executor.shutdownNow();
        }
    }

    private BookingCreationService creationService(
            UUID eventId, UUID tierId, BigDecimal unitPrice, EventCapacityClient eventCapacity
    ) {
        EventCatalogClient eventCatalog = requestedEventId -> {
            assertEquals(eventId, requestedEventId);
            return new EventCatalogClient.EventDetails(
                    "PUBLISHED",
                    List.of(new EventCatalogClient.TicketTier(tierId, unitPrice, "MAD"))
            );
        };

        return new BookingCreationService(
                attemptRepository,
                repository,
                idempotency,
                new BookingCreationRules(10),
                new BookingEventCatalog(eventCatalog),
                new BookingPricing(),
                new BookingCapacity(eventCapacity, objectMapper),
                org.mockito.Mockito.mock(com.ticketflow.bookingservice.service.BookingCustomerEligibility.class),
                Duration.ofMinutes(15),
                transactionManager, new com.ticketflow.bookingservice.persistence.EventBookingGuard(jdbc)
        );
    }

    @Test
    void creeUneReservationParHttpPuisRejoueLaMemeDemande() throws Exception {
        var customerId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        var tierId = UUID.randomUUID();
        var key = "test-http-" + UUID.randomUUID();
        var unitPrice = new BigDecimal("150.00");
        var heldBookingId = new AtomicReference<UUID>();
        var reservationCalls = new AtomicInteger();

        EventCapacityClient eventCapacity = new EventCapacityClient() {
            @Override
            public CapacityResponse reserve(UUID requestedEventId, CapacityRequest hold) {
                assertEquals(eventId, requestedEventId);
                assertEquals(List.of(new CapacityLine(tierId, 2)), hold.lines());
                reservationCalls.incrementAndGet();
                heldBookingId.set(hold.bookingId());

                return new CapacityResponse(
                        hold.bookingId(), requestedEventId, "RESERVED",
                        List.of(new ReservedLine(tierId, 2, 8))
                );
            }

            @Override
            public ResponseEntity<CapacityResponse> release(UUID requestedEventId, UUID bookingId) {
                throw new AssertionError("Une création réussie doit conserver les places.");
            }
        };

        var creation = creationService(eventId, tierId, unitPrice, eventCapacity);
        var mvc = MockMvcBuilders.standaloneSetup(new BookingController(creation)).build();
        var path = "/api/v1/bookings";
        var body = """
            {
              "eventId": "%s",
              "lines": [{"ticketTierId": "%s", "quantity": 2}]
            }
            """.formatted(eventId, tierId);

        var created = mvc.perform(post(path)
                        .principal(customerId::toString)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.lines[0].quantity").value(2))
                .andReturn();

        var bookingId = heldBookingId.get();
        assertNotNull(bookingId);
        assertEquals(path + "/" + bookingId, created.getResponse().getHeader("Location"));

        mvc.perform(post(path)
                        .principal(customerId::toString)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(bookingId.toString()))
                .andExpect(header().doesNotExist("Location"));

        assertEquals(1, reservationCalls.get());

        entityManager.clear();
        var saved = repository.findById(bookingId).orElseThrow();
        assertEquals(customerId, saved.getCustomerId());
        assertEquals(new BigDecimal("300.00"), saved.getTotalAmount());
        assertEquals(unitPrice, saved.getLines().getFirst().getUnitPriceSnapshot());
    }

    @Test
    void consulteUniquementLesReservationsDuClientConcerne() {
        var customerId = UUID.randomUUID();
        var otherCustomerId = UUID.randomUUID();
        var bookingId = UUID.randomUUID();
        var otherBookingId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        var tierId = UUID.randomUUID();
        var now = Instant.parse("2026-12-06T10:00:00Z");
        var expiresAt = now.plusSeconds(900);
        var unitPrice = new BigDecimal("150.00");

        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(tierId, 1, unitPrice)),
                unitPrice,
                "MAD"
        );

        repository.saveAndFlush(new Booking(
                bookingId, customerId, eventId, "consultation-1", quote, now, expiresAt
        ));
        repository.saveAndFlush(new Booking(
                otherBookingId, otherCustomerId, eventId, "consultation-2", quote, now, expiresAt
        ));
        entityManager.clear();

        var page = repository.findAllByCustomerId(customerId, PageRequest.of(0, 10));

        assertEquals(1L, page.getTotalElements());
        assertEquals(bookingId, page.getContent().getFirst().getId());

        var detail = repository.findByIdAndCustomerId(bookingId, customerId).orElseThrow();

        assertEquals(tierId, detail.getLines().getFirst().getTicketTierId());
        assertTrue(repository.findByIdAndCustomerId(bookingId, otherCustomerId).isEmpty());
    }

    @Test
    void leDetailEstVisibleUniquementPourLeProprietaire() throws Exception {
        var bookingId = UUID.randomUUID();
        var customerId = UUID.randomUUID();
        var otherCustomerId = UUID.randomUUID();
        var ticketTierId = UUID.randomUUID();
        var now = Instant.parse("2026-12-06T10:00:00Z");
        var price = new BigDecimal("150.00");

        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(ticketTierId, 1, price)),
                price,
                "MAD"
        );

        repository.saveAndFlush(new Booking(
                bookingId, customerId, UUID.randomUUID(), "test-detail",
                quote, now, now.plusSeconds(900)
        ));
        entityManager.clear();

        var mvc = MockMvcBuilders.standaloneSetup(new BookingQueryController(repository)).build();

        mvc.perform(get("/api/v1/bookings/{id}", bookingId)
                        .principal(customerId::toString))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(bookingId.toString()))
                .andExpect(jsonPath("$.lines[0].ticketTierId").value(ticketTierId.toString()));

        mvc.perform(get("/api/v1/bookings/{id}", bookingId)
                        .principal(otherCustomerId::toString))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BOOKING_NOT_FOUND"));

        mvc.perform(get("/api/v1/bookings/{id}", bookingId))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void listeLesReservationsDuClientAvecPaginationEtFiltre() throws Exception {
        var customerId = UUID.randomUUID();
        var otherCustomerId = UUID.randomUUID();
        var oldId = UUID.randomUUID();
        var recentId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        var now = Instant.parse("2026-12-06T10:00:00Z");
        var price = new BigDecimal("150.00");

        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(UUID.randomUUID(), 1, price)),
                price,
                "MAD"
        );

        repository.saveAndFlush(new Booking(
                oldId, customerId, eventId, "liste-ancienne",
                quote, now.minusSeconds(60), now.plusSeconds(840)
        ));
        repository.saveAndFlush(new Booking(
                recentId, customerId, eventId, "liste-recente",
                quote, now, now.plusSeconds(900)
        ));
        repository.saveAndFlush(new Booking(
                UUID.randomUUID(), otherCustomerId, eventId, "liste-autre-client",
                quote, now.plusSeconds(60), now.plusSeconds(960)
        ));
        entityManager.clear();

        var mvc = MockMvcBuilders.standaloneSetup(new BookingQueryController(repository)).build();
        var path = "/api/v1/me/bookings";

        mvc.perform(get(path).principal(customerId::toString)
                        .param("size", "1").param("status", "PENDING_PAYMENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(1))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.content[0].id").value(recentId.toString()));

        mvc.perform(get(path).principal(customerId::toString)
                        .param("page", "1").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(oldId.toString()));

        mvc.perform(get(path).principal(customerId::toString).param("status", "EXPIRED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty());

        mvc.perform(get(path).principal(customerId::toString).param("size", "51"))
                .andExpect(status().isBadRequest());

        mvc.perform(get(path)).andExpect(status().isUnauthorized());
    }

    @Test
    void trouveLesReservationsEnAttenteArriveesAEcheance() {
        var customerId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        var overdueId = UUID.randomUUID();
        var dueNowId = UUID.randomUUID();
        var futureId = UUID.randomUUID();
        var cutoff = Instant.parse("2026-12-06T10:00:00Z");
        var createdAt = cutoff.minusSeconds(900);
        var price = new BigDecimal("150.00");

        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(UUID.randomUUID(), 1, price)),
                price,
                "MAD"
        );

        repository.saveAndFlush(new Booking(
                overdueId, customerId, eventId, "expiration-depassee",
                quote, createdAt, cutoff.minusSeconds(1)
        ));
        repository.saveAndFlush(new Booking(
                dueNowId, customerId, eventId, "expiration-maintenant",
                quote, createdAt, cutoff
        ));
        repository.saveAndFlush(new Booking(
                futureId, customerId, eventId, "expiration-future",
                quote, createdAt, cutoff.plusSeconds(1)
        ));
        entityManager.clear();

        var pageable = PageRequest.of(0, 50, Sort.by("expiresAt", "id"));
        var dueBookings = repository.findAllByStatusAndExpiresAtLessThanEqual(
                "PENDING_PAYMENT", cutoff, pageable
        );

        assertEquals(
                List.of(overdueId, dueNowId),
                dueBookings.getContent().stream().map(Booking::getId).toList()
        );
    }

    @Test
    void expireSeulementUneReservationEnAttenteArriveeAEcheance() {
        var customerId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        var dueId = UUID.randomUUID();
        var futureId = UUID.randomUUID();
        var confirmedId = UUID.randomUUID();
        var cutoff = Instant.parse("2026-12-06T10:00:00Z");
        var createdAt = cutoff.minusSeconds(900);
        var price = new BigDecimal("150.00");

        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(UUID.randomUUID(), 1, price)),
                price,
                "MAD"
        );

        repository.saveAndFlush(new Booking(
                dueId, customerId, eventId, "transition-expiration",
                quote, createdAt, cutoff
        ));
        repository.saveAndFlush(new Booking(
                futureId, customerId, eventId, "transition-future",
                quote, createdAt, cutoff.plusSeconds(1)
        ));
        repository.saveAndFlush(new Booking(
                confirmedId, customerId, eventId, "transition-confirmee",
                quote, createdAt, cutoff
        ));
        jdbc.update("UPDATE booking SET status = ? WHERE id = ?", "CONFIRMED", confirmedId);
        entityManager.clear();

        assertEquals(1, repository.expireIfDue(dueId, cutoff));
        assertEquals(0, repository.expireIfDue(dueId, cutoff));
        assertEquals(0, repository.expireIfDue(futureId, cutoff));
        assertEquals(0, repository.expireIfDue(confirmedId, cutoff));

        var expired = repository.findById(dueId).orElseThrow();
        assertEquals("EXPIRED", expired.getStatus());
        assertEquals(cutoff, expired.getUpdatedAt());

        assertEquals("PENDING_PAYMENT", repository.findById(futureId).orElseThrow().getStatus());
        assertEquals("CONFIRMED", repository.findById(confirmedId).orElseThrow().getStatus());
    }

    @Test
    void enregistreUneSeuleLiberationQuandUneReservationExpire() {
        var bookingId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        var cutoff = Instant.parse("2026-12-06T10:00:00Z");
        var price = new BigDecimal("150.00");

        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(UUID.randomUUID(), 1, price)),
                price,
                "MAD"
        );

        repository.saveAndFlush(new Booking(
                bookingId, UUID.randomUUID(), eventId, "test-liberation-expiration",
                quote, cutoff.minusSeconds(900), cutoff
        ));

        assertTrue(expiration.expire(bookingId, cutoff));
        assertFalse(expiration.expire(bookingId, cutoff));

        assertEquals("EXPIRED", repository.findById(bookingId).orElseThrow().getStatus());

        var pendingEventId = jdbc.queryForObject("""
            SELECT event_id
            FROM booking_capacity_release
            WHERE booking_id = ?
              AND released_at IS NULL
            """, UUID.class, bookingId);

        assertEquals(eventId, pendingEventId);

        String storedJson = jdbc.queryForObject("""
        SELECT payload::text
        FROM booking_outbox
        WHERE booking_id = ?
          AND event_type = 'BookingExpired'
          AND published_at IS NULL
        """, String.class, bookingId);

        var message = objectMapper.readTree(storedJson);

        assertEquals("BookingExpired", message.path("eventType").asString());
        assertEquals(
                UUID.fromString(message.path("aggregateId").asString()),
                UUID.fromString(message.path("correlationId").asString())
        );
        assertEquals(bookingId.toString(), message.path("aggregateId").asString());
        assertEquals(eventId.toString(), message.path("payload").path("eventId").asString());

        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        String expiredTopic = "booking.expired";
        String key = bookingId.toString();

        when(kafka.send(expiredTopic, key, storedJson))
                .thenReturn(CompletableFuture.completedFuture(null));

        var publisher = new BookingConfirmedPublisher(
                jdbc, kafka, "booking.confirmed", expiredTopic, "booking.created", "booking.cancelled"
        );
        publisher.publishNextExpired();
        publisher.publishNextExpired();

        verify(kafka, times(1)).send(expiredTopic, key, storedJson);
        assertEquals(Boolean.TRUE, jdbc.queryForObject("""
                SELECT published_at IS NOT NULL
                FROM booking_outbox
                WHERE booking_id = ? AND event_type = 'BookingExpired'
                """, Boolean.class, bookingId));

    }

    @Test
    void reprendLaLiberationDUneReservationExpireeJusquaConfirmation() {
        var bookingId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        var tierId = UUID.randomUUID();
        var cutoff = Instant.parse("2026-12-06T10:00:00Z");
        var price = new BigDecimal("150.00");
        var releaseCalls = new AtomicInteger();

        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(tierId, 1, price)),
                price,
                "MAD"
        );

        repository.saveAndFlush(new Booking(
                bookingId, UUID.randomUUID(), eventId, "test-reprise-expiration",
                quote, cutoff.minusSeconds(900), cutoff
        ));

        EventCapacityClient eventCapacity = new EventCapacityClient() {
            @Override
            public CapacityResponse reserve(UUID requestedEventId, CapacityRequest hold) {
                throw new AssertionError("L'expiration doit uniquement libérer les places.");
            }

            @Override
            public ResponseEntity<CapacityResponse> release(UUID requestedEventId, UUID requestedBookingId) {
                assertEquals(eventId, requestedEventId);
                assertEquals(bookingId, requestedBookingId);

                if (releaseCalls.incrementAndGet() == 1) {
                    return null;
                }

                return ResponseEntity.ok(new CapacityResponse(
                        bookingId, eventId, "RELEASED",
                        List.of(new ReservedLine(tierId, 1, 9))
                ));
            }
        };

        var service = new BookingExpirationService(
                repository, jdbc, new BookingCapacity(eventCapacity, objectMapper)
        );
        var scheduler = new BookingExpirationScheduler(repository, service);

        String confirmationQuery = """
            SELECT released_at IS NOT NULL
            FROM booking_capacity_release
            WHERE booking_id = ?
            """;

        // Premier passage : la réservation expire et la libération reste en attente.
        scheduler.runCycle(cutoff);

        assertEquals("EXPIRED", repository.findById(bookingId).orElseThrow().getStatus());
        assertEquals(1, releaseCalls.get());
        assertEquals(Boolean.FALSE, jdbc.queryForObject(
                confirmationQuery, Boolean.class, bookingId
        ));

        // Deuxième passage : Event confirme la libération.
        scheduler.runCycle(cutoff);

        assertEquals(2, releaseCalls.get());
        assertEquals(Boolean.TRUE, jdbc.queryForObject(
                confirmationQuery, Boolean.class, bookingId
        ));

        // Troisième passage : la libération confirmée ne déclenche aucun nouvel appel.
        scheduler.runCycle(cutoff);

        assertEquals(2, releaseCalls.get());
    }

    @Test
    void confirmeUneLiberation204EtNeRejouePlusAucunAppel() {
        var bookingId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        var tierId = UUID.randomUUID();
        var cutoff = Instant.parse("2026-12-06T10:00:00Z");
        var price = new BigDecimal("150.00");
        var releaseCalls = new AtomicInteger();

        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(tierId, 1, price)),
                price, "MAD"
        );

        repository.saveAndFlush(new Booking(
                bookingId, UUID.randomUUID(), eventId, "test-liberation-204",
                quote, cutoff.minusSeconds(900), cutoff
        ));

        EventCapacityClient eventCapacity = new EventCapacityClient() {
            @Override
            public CapacityResponse reserve(UUID requestedEventId, CapacityRequest hold) {
                throw new AssertionError("L'expiration doit uniquement libérer les places.");
            }

            @Override
            public ResponseEntity<CapacityResponse> release(
                    UUID requestedEventId, UUID requestedBookingId
            ) {
                assertEquals(eventId, requestedEventId);
                assertEquals(bookingId, requestedBookingId);
                releaseCalls.incrementAndGet();

                return ResponseEntity.noContent().build();
            }
        };

        assertTrue(expiration.expire(bookingId, cutoff));

        var service = new BookingExpirationService(
                repository, jdbc, new BookingCapacity(eventCapacity, objectMapper)
        );
        var scheduler = new BookingExpirationScheduler(repository, service);

        scheduler.runCycle(cutoff);

        assertEquals(1, releaseCalls.get());
        assertEquals(Boolean.TRUE, jdbc.queryForObject("""
            SELECT released_at IS NOT NULL
            FROM booking_capacity_release
            WHERE booking_id = ?
            """, Boolean.class, bookingId));

        scheduler.runCycle(cutoff);

        assertEquals(1, releaseCalls.get());
    }


    @Test
    void confirmeUneSeuleFoisEtRespecteLEcheance() {
        var bookingId = UUID.randomUUID();
        var dueBookingId = UUID.randomUUID();
        var customerId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        var now = Instant.parse("2026-12-06T10:00:00Z");
        var price = new BigDecimal("150.00");

        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(UUID.randomUUID(), 1, price)),
                price,
                "MAD"
        );

        repository.saveAndFlush(new Booking(
                bookingId, customerId, eventId, "test-confirmation",
                quote, now.minusSeconds(900), now.plusSeconds(60)
        ));
        repository.saveAndFlush(new Booking(
                dueBookingId, customerId, eventId, "test-paiement-a-echeance",
                quote, now.minusSeconds(900), now
        ));

        assertEquals(1, repository.confirmIfPendingAndNotExpired(
                bookingId, "payment-001", now
        ));
        assertEquals(0, repository.confirmIfPendingAndNotExpired(
                bookingId, "payment-002", now
        ));
        assertEquals(0, repository.confirmIfPendingAndNotExpired(
                dueBookingId, "payment-003", now
        ));

        var confirmed = repository.findById(bookingId).orElseThrow();
        assertEquals("CONFIRMED", confirmed.getStatus());
        assertEquals("payment-001", confirmed.getPaymentReference());
        assertEquals(now, confirmed.getUpdatedAt());

        var due = repository.findById(dueBookingId).orElseThrow();
        assertEquals("PENDING_PAYMENT", due.getStatus());
    }

    @Test
    void enregistreUnSeulBookingConfirmedAvecLesIdentifiantsDesLignes() {
        var bookingId = UUID.randomUUID();
        var customerId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        var tierId = UUID.randomUUID();
        var now = Instant.parse("2026-12-06T10:00:00Z");
        var price = new BigDecimal("150.00");

        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(tierId, 2, price)),
                new BigDecimal("300.00"),
                "MAD"
        );

        var booking = repository.saveAndFlush(new Booking(
                bookingId, customerId, eventId, "test-confirmation-outbox",
                quote, now.minusSeconds(60), now.plusSeconds(60)
        ));
        var bookingLineId = booking.getLines().getFirst().getId();

        assertEquals(BookingConfirmationService.PaymentResult.CONFIRMED,
                confirmation.processPayment(bookingId, "payment-outbox-001", now, "11111111-1111-4111-8111-111111111111"));
        assertEquals(BookingConfirmationService.PaymentResult.DUPLICATE,
                confirmation.processPayment(bookingId, "payment-outbox-001", now, "11111111-1111-4111-8111-111111111111"));

        assertEquals("CONFIRMED", repository.findById(bookingId).orElseThrow().getStatus());

        var storedJson = jdbc.queryForObject("""
            SELECT payload::text
            FROM booking_outbox
            WHERE booking_id = ? AND published_at IS NULL
            """, String.class, bookingId);

        var message = objectMapper.readTree(storedJson);
        var payload = message.path("payload");
        var line = payload.path("lines").get(0);

        assertEquals("BookingConfirmed", message.path("eventType").asString());
        assertEquals(bookingId.toString(), message.path("aggregateId").asString());
        assertEquals("11111111-1111-4111-8111-111111111111", message.path("correlationId").asString());
        assertEquals("11111111-1111-4111-8111-111111111111", jdbc.queryForObject("""
            SELECT correlation_id
            FROM booking_outbox
            WHERE booking_id = ? AND event_type = 'BookingConfirmed'
            """, String.class, bookingId));
        assertEquals(customerId.toString(), payload.path("customerId").asString());
        assertEquals(bookingLineId.toString(), line.path("bookingLineId").asString());
        assertEquals(tierId.toString(), line.path("ticketTierId").asString());
        assertEquals(2, line.path("quantity").asInt());


        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);

        String topic = "booking.confirmed";
        String key = bookingId.toString();

        when(kafka.send(topic, key, storedJson))
                .thenReturn(CompletableFuture.<SendResult<String, String>>failedFuture(
                        new IllegalStateException("Kafka indisponible")
                ))
                .thenReturn(CompletableFuture.completedFuture(null));

        var publisher = new BookingConfirmedPublisher(
                jdbc, kafka, topic, "booking.expired", "booking.created", "booking.cancelled"
        );

        String publicationQuery = """
        SELECT published_at IS NOT NULL
        FROM booking_outbox
        WHERE booking_id = ?
        """;

        assertThrows(IllegalStateException.class, publisher::publishNext);
        assertEquals(Boolean.FALSE, jdbc.queryForObject(
                publicationQuery, Boolean.class, bookingId
        ));

        publisher.publishNext();
        assertEquals(Boolean.TRUE, jdbc.queryForObject(
                publicationQuery, Boolean.class, bookingId
        ));

        publisher.publishNext();
        verify(kafka, times(2)).send(topic, key, storedJson);
    }

    @Test
    void confirmeLaReservationALaReceptionDuPaiementEtSupporteLeRejeu() {
        var bookingId = UUID.randomUUID();
        var paymentId = UUID.randomUUID();
        var now = Instant.now();
        var price = new BigDecimal("150.00");

        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(UUID.randomUUID(), 1, price)),
                price,
                "MAD"
        );

        repository.saveAndFlush(new Booking(
                bookingId, UUID.randomUUID(), UUID.randomUUID(), "test-paiement-kafka",
                quote, now.minusSeconds(60), now.plusSeconds(300)
        ));

        var listener = new PaymentSucceededListener(objectMapper, confirmation);

        String message = """
            {
              "eventId": "%s",
              "eventType": "PaymentSucceeded",
              "schemaVersion": 1,
              "occurredAt": "%s",
              "paymentId": "%s",
              "bookingId": "%s",
              "correlationId": "22222222-2222-4222-8222-222222222222"
            }
            """.formatted(UUID.randomUUID(), now, paymentId, bookingId);

        listener.onPaymentSucceeded(message);
        listener.onPaymentSucceeded(message);

        var confirmed = repository.findById(bookingId).orElseThrow();
        assertEquals("CONFIRMED", confirmed.getStatus());
        assertEquals(paymentId.toString(), confirmed.getPaymentReference());

        var messages = jdbc.queryForObject("""
            SELECT COUNT(*)
            FROM booking_outbox
            WHERE booking_id = ?
            """, Long.class, bookingId);

        assertEquals(1L, messages.longValue());

        var storedPaymentMessage = jdbc.queryForObject("""
            SELECT payload::text
            FROM booking_outbox
            WHERE booking_id = ? AND event_type = 'BookingConfirmed'
            """, String.class, bookingId);

        var storedPaymentEnvelope = objectMapper.readTree(storedPaymentMessage);
        assertEquals("22222222-2222-4222-8222-222222222222", storedPaymentEnvelope.path("correlationId").asString());
        assertEquals("22222222-2222-4222-8222-222222222222", jdbc.queryForObject("""
            SELECT correlation_id
            FROM booking_outbox
            WHERE booking_id = ? AND event_type = 'BookingConfirmed'
            """, String.class, bookingId));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void publieUneConfirmationPourLeTestAvecTicket() {
        String broker = System.getenv("TEAM_KAFKA_BOOTSTRAP_SERVERS");
        assumeTrue(broker != null && !broker.isBlank(),
                "Renseigne l'adresse du Kafka de test de l'équipe.");

        var bookingId = UUID.randomUUID();
        var bookingLineTierId = UUID.randomUUID();
        var now = Instant.now();
        var unitPrice = new BigDecimal("150.00");

        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(bookingLineTierId, 2, unitPrice)),
                new BigDecimal("300.00"),
                "MAD"
        );

        repository.saveAndFlush(new Booking(
                bookingId, UUID.randomUUID(), UUID.randomUUID(),
                "test-ticket-" + bookingId, quote, now, now.plusSeconds(900)
        ));

        assertTrue(confirmation.confirm(bookingId, "test-payment-" + bookingId, Instant.now()));

        var producerFactory = new DefaultKafkaProducerFactory<String, String>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, broker,
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.ACKS_CONFIG, "all"
        ));

        try {
            var kafka = new KafkaTemplate<>(producerFactory);
            var publisher = new BookingConfirmedPublisher(
                    jdbc, kafka, "booking.confirmed", "booking.expired", "booking.created", "booking.cancelled"
            );

            new TransactionTemplate(transactionManager)
                    .executeWithoutResult(status -> publisher.publishNext());

            Boolean published = jdbc.queryForObject("""
                SELECT published_at IS NOT NULL
                FROM booking_outbox
                WHERE booking_id = ?
                """, Boolean.class, bookingId);

            assertEquals(Boolean.TRUE, published);
            System.out.println("bookingId à envoyer au camarade Ticket : " + bookingId);
        } finally {
            producerFactory.destroy();
        }
    }

    @Test
    void seulLeProprietairePeutAnnulerUneReservationEnAttente() {
        var bookingId = UUID.randomUUID();
        var confirmedId = UUID.randomUUID();
        var customerId = UUID.randomUUID();
        var otherCustomerId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        var now = Instant.parse("2026-12-07T10:00:00Z");
        var price = new BigDecimal("150.00");

        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(UUID.randomUUID(), 1, price)),
                price,
                "MAD"
        );

        repository.saveAndFlush(new Booking(
                bookingId, customerId, eventId, "test-annulation",
                quote, now.minusSeconds(60), now.plusSeconds(900)
        ));
        repository.saveAndFlush(new Booking(
                confirmedId, customerId, eventId, "test-annulation-confirmee",
                quote, now.minusSeconds(60), now.plusSeconds(900)
        ));
        assertEquals(1, repository.confirmIfPendingAndNotExpired(
                confirmedId, "payment-test-annulation", now
        ));

        assertEquals(0, repository.cancelPendingBooking(
                bookingId, otherCustomerId, "Tentative d'un autre client", now
        ));
        assertEquals(1, repository.cancelPendingBooking(
                bookingId, customerId, "Changement de programme", now
        ));
        assertEquals(0, repository.cancelPendingBooking(
                bookingId, customerId, "Nouveau motif", now
        ));
        assertEquals(0, repository.cancelPendingBooking(
                confirmedId, customerId, "Demande après paiement", now
        ));

        var cancelled = repository.findById(bookingId).orElseThrow();
        assertEquals("CANCELLED", cancelled.getStatus());
        assertEquals("Changement de programme", cancelled.getCancelReason());
        assertEquals("CONFIRMED", repository.findById(confirmedId).orElseThrow().getStatus());
    }

    @Test
    void annuleEtEnregistreUneSeuleDemandeDeLiberation() {
        var bookingId = UUID.randomUUID();
        var customerId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        var now = Instant.parse("2026-12-07T10:00:00Z");
        var price = new BigDecimal("150.00");

        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(UUID.randomUUID(), 1, price)),
                price,
                "MAD"
        );

        repository.saveAndFlush(new Booking(
                bookingId, customerId, eventId, "test-annulation-liberation",
                quote, now.minusSeconds(60), now.plusSeconds(900)
        ));

        assertTrue(cancellation.cancel(bookingId, customerId, "Empêchement", now));
        assertFalse(cancellation.cancel(bookingId, customerId, "Deuxième demande", now));

        var cancelled = repository.findById(bookingId).orElseThrow();
        assertEquals("CANCELLED", cancelled.getStatus());
        assertEquals("Empêchement", cancelled.getCancelReason());

        var pendingEventId = jdbc.queryForObject("""
            SELECT event_id
            FROM booking_capacity_release
            WHERE booking_id = ?
              AND released_at IS NULL
            """, UUID.class, bookingId);

        assertEquals(eventId, pendingEventId);

        String storedJson = jdbc.queryForObject("""
        SELECT payload::text
        FROM booking_outbox
        WHERE booking_id = ?
          AND event_type = 'BookingCancelled'
          AND published_at IS NULL
        """, String.class, bookingId);

        var message = objectMapper.readTree(storedJson);

        assertEquals("BookingCancelled", message.path("eventType").asString());
        assertEquals(
                UUID.fromString(message.path("aggregateId").asString()),
                UUID.fromString(message.path("correlationId").asString())
        );
        assertEquals(bookingId.toString(), message.path("aggregateId").asString());
        assertEquals(eventId.toString(), message.path("payload").path("eventId").asString());
        assertEquals("CANCELLED", message.path("payload").path("status").asString());

        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        String cancelledTopic = "booking.cancelled";
        String kafkaKey = bookingId.toString();

        when(kafka.send(cancelledTopic, kafkaKey, storedJson))
                .thenReturn(CompletableFuture.completedFuture(null));

        var publisher = new BookingConfirmedPublisher(
                jdbc, kafka, "booking.confirmed", "booking.expired", "booking.created", cancelledTopic
        );

        publisher.publishNextCancelled();
        publisher.publishNextCancelled();

        verify(kafka, times(1)).send(cancelledTopic, kafkaKey, storedJson);
        assertEquals(Boolean.TRUE, jdbc.queryForObject("""
                SELECT published_at IS NOT NULL
                FROM booking_outbox
                WHERE booking_id = ? AND event_type = 'BookingCancelled'
                """, Boolean.class, bookingId));
    }

    @Test
    void annuleParHttpUniquementPourLeProprietaire() throws Exception {
        var bookingId = UUID.randomUUID();
        var customerId = UUID.randomUUID();
        var otherCustomerId = UUID.randomUUID();
        var now = Instant.now();
        var price = new BigDecimal("150.00");

        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(UUID.randomUUID(), 1, price)),
                price,
                "MAD"
        );

        repository.saveAndFlush(new Booking(
                bookingId, customerId, UUID.randomUUID(), "test-annulation-http",
                quote, now, now.plusSeconds(900)
        ));

        var mvc = MockMvcBuilders.standaloneSetup(
                new BookingCancellationController(cancellation, repository)
        ).build();

        String path = "/api/v1/bookings/{id}/cancel";

        mvc.perform(post(path, bookingId))
                .andExpect(status().isUnauthorized());

        mvc.perform(post(path, bookingId).principal(otherCustomerId::toString))
                .andExpect(status().isForbidden());

        mvc.perform(post(path, bookingId).principal(customerId::toString)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"reason":"Changement de programme"}
                            """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(bookingId.toString()))
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertEquals("Changement de programme",
                repository.findById(bookingId).orElseThrow().getCancelReason());

        var cancelled = repository.findById(bookingId).orElseThrow();
        var eventId = cancelled.getEventId();
        var line = cancelled.getLines().getFirst();
        var releaseCalls = new AtomicInteger();

        EventCapacityClient eventCapacity = new EventCapacityClient() {
            @Override
            public CapacityResponse reserve(UUID requestedEventId, CapacityRequest hold) {
                throw new AssertionError("Une annulation doit libérer les places.");
            }

            @Override
            public ResponseEntity<CapacityResponse> release(UUID requestedEventId, UUID requestedBookingId) {
                assertEquals(eventId, requestedEventId);
                assertEquals(bookingId, requestedBookingId);
                releaseCalls.incrementAndGet();

                return ResponseEntity.ok(new CapacityResponse(
                        bookingId, eventId, "RELEASED",
                        List.of(new ReservedLine(line.getTicketTierId(), line.getQuantity(), 9))
                ));
            }
        };

        var releaseService = new BookingExpirationService(
                repository, jdbc, new BookingCapacity(eventCapacity, objectMapper)
        );
        var scheduler = new BookingExpirationScheduler(repository, releaseService);

// La date de référence évite d'expirer d'autres réservations pendant ce test.
        scheduler.runCycle(Instant.EPOCH);

        assertEquals(1, releaseCalls.get());

        Boolean released = jdbc.queryForObject("""
        SELECT released_at IS NOT NULL
        FROM booking_capacity_release
        WHERE booking_id = ?
        """, Boolean.class, bookingId);

        assertEquals(Boolean.TRUE, released);

        scheduler.runCycle(Instant.EPOCH);

        assertEquals(1, releaseCalls.get());

        mvc.perform(post(path, bookingId).principal(customerId::toString))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void recupereUneRetenueSansNouvelleDemandeClient() {
        var eventId = UUID.randomUUID();
        var tierId = UUID.randomUUID();
        var held = new AtomicReference<UUID>();
        var releases = new AtomicInteger();
        EventCapacityClient eventCapacity = new EventCapacityClient() {
            @Override
            public CapacityResponse reserve(UUID id, CapacityRequest request) {
                held.set(request.bookingId());
                // Event has retained capacity, but Booking receives a timeout.
                var timeout = mock(feign.FeignException.class);
                when(timeout.status()).thenReturn(-1);
                throw timeout;
            }
            @Override
            public ResponseEntity<CapacityResponse> release(UUID id, UUID bookingId) {
                assertEquals(eventId, id);
                assertEquals(held.get(), bookingId);
                releases.incrementAndGet();
                return ResponseEntity.ok(new CapacityResponse(bookingId, id, "RELEASED", List.of()));
            }
        };
        var creation = creationService(eventId, tierId, new BigDecimal("150.00"), eventCapacity);
        var request = new CreateBookingRequest(eventId, List.of(new CreateBookingRequest.Line(tierId, 1)));
        var error = assertThrows(BookingCreationRules.Violation.class,
                () -> creation.create(UUID.randomUUID(), UUID.randomUUID().toString(), request));
        assertEquals("DEPENDENCY_UNAVAILABLE", error.code());
        assertNotNull(held.get());
        assertFalse(repository.existsById(held.get()));
        jdbc.update("UPDATE booking_attempt SET created_at = CURRENT_TIMESTAMP - INTERVAL '2 minutes' WHERE booking_id = ?", held.get());
        var scheduler = new BookingReleaseScheduler(attemptRepository, creation);
        scheduler.retryPendingReleases();
        scheduler.retryPendingReleases();
        assertEquals(1, releases.get());
        assertEquals(Boolean.TRUE, jdbc.queryForObject(
                "SELECT released_at IS NOT NULL FROM booking_attempt WHERE booking_id = ?", Boolean.class, held.get()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"EXPIRED", "CANCELLED", "PENDING_PAYMENT"})
    void gardeUneTraceUniqueDuPaiementTardif(String status) {
        var bookingId = UUID.randomUUID();
        var paymentId = UUID.randomUUID().toString();
        var now = Instant.now();
        var price = new BigDecimal("150.00");
        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(UUID.randomUUID(), 1, price)), price, "MAD");
        repository.saveAndFlush(new Booking(bookingId, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID().toString(), quote, now.minusSeconds(120), now.minusSeconds(30)));
        jdbc.update("UPDATE booking SET status = ? WHERE id = ?", status, bookingId);
        entityManager.clear();
        assertEquals(BookingConfirmationService.PaymentResult.REVIEW_REQUIRED,
                confirmation.processPayment(bookingId, paymentId, now));
        assertEquals(BookingConfirmationService.PaymentResult.REVIEW_REQUIRED,
                confirmation.processPayment(bookingId, paymentId, now));
        assertEquals(status, repository.findById(bookingId).orElseThrow().getStatus());
        assertEquals(1L, jdbc.queryForObject(
                "SELECT COUNT(*) FROM booking_payment_review WHERE booking_id = ? AND reason = 'LATE_PAYMENT'",
                Long.class, bookingId).longValue());
        assertEquals(0L, jdbc.queryForObject(
                "SELECT COUNT(*) FROM booking_outbox WHERE booking_id = ? AND event_type = 'BookingConfirmed'",
                Long.class, bookingId).longValue());
    }

    @Test
    void refuseLeRejeuAvecDeuxLignesIdentiques() {
        var customerId = UUID.randomUUID();
        var eventId = UUID.randomUUID();
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        var bookingId = UUID.randomUUID();
        var key = UUID.randomUUID().toString();
        var price = new BigDecimal("100.00");
        var now = Instant.now();
        repository.saveAndFlush(new Booking(bookingId, customerId, eventId, key,
                new BookingPricing.Quote(List.of(new BookingPricing.PricedLine(a, 1, price),
                        new BookingPricing.PricedLine(b, 1, price)), price.add(price), "MAD"),
                now, now.plusSeconds(900)));
        entityManager.clear();
        var reordered = new CreateBookingRequest(eventId, List.of(new CreateBookingRequest.Line(b, 1), new CreateBookingRequest.Line(a, 1)));
        assertEquals(bookingId, idempotency.findReplay(customerId, key, reordered).orElseThrow().getId());
        var duplicate = new CreateBookingRequest(eventId, List.of(new CreateBookingRequest.Line(a, 1), new CreateBookingRequest.Line(a, 1)));
        assertEquals("IDEMPOTENCY_CONFLICT", assertThrows(BookingCreationRules.Violation.class,
                () -> idempotency.findReplay(customerId, key, duplicate)).code());
        assertEquals("VALIDATION_ERROR", assertThrows(BookingCreationRules.Violation.class,
                () -> creationService(eventId, a, price, mock(EventCapacityClient.class)).create(customerId, key, duplicate)).code());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void simulePaymentBookingTicketAvecKafkaLocal() throws Exception {
        String broker = System.getenv("TEAM_KAFKA_BOOTSTRAP_SERVERS");
        assumeTrue(broker != null && !broker.isBlank(), "Configure le Kafka local de simulation.");

        var bookingId = UUID.randomUUID();
        var paymentId = UUID.randomUUID();
        var tierId = UUID.randomUUID();
        var now = Instant.now();
        var suffix = UUID.randomUUID().toString();
        var paymentTopic = "payment.succeeded.simulation." + suffix;
        var confirmedTopic = "booking.confirmed.simulation." + suffix;
        var price = new BigDecimal("150.00");
        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(tierId, 2, price)),
                price.multiply(BigDecimal.valueOf(2)), "MAD");
        var saved = repository.saveAndFlush(new Booking(bookingId, UUID.randomUUID(),
                UUID.randomUUID(), suffix, quote, now, now.plusSeconds(900)));
        var lineId = saved.getLines().getFirst().getId();

        var producerFactory = new DefaultKafkaProducerFactory<String, String>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, broker,
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.ACKS_CONFIG, "all"));
        var consumerProperties = Map.<String, Object>of(
                org.apache.kafka.clients.consumer.ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, broker,
                org.apache.kafka.clients.consumer.ConsumerConfig.GROUP_ID_CONFIG, "booking-simulation-" + suffix,
                org.apache.kafka.clients.consumer.ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                org.apache.kafka.clients.consumer.ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false,
                org.apache.kafka.clients.consumer.ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                org.apache.kafka.common.serialization.StringDeserializer.class,
                org.apache.kafka.clients.consumer.ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                org.apache.kafka.common.serialization.StringDeserializer.class);
        try (var consumer = new org.apache.kafka.clients.consumer.KafkaConsumer<String, String>(consumerProperties)) {
            var kafka = new KafkaTemplate<>(producerFactory);
            String paymentJson = """
                {"eventId":"%s","eventType":"PaymentSucceeded","schemaVersion":1,
                 "occurredAt":"%s","paymentId":"%s","bookingId":"%s","correlationId":"%s"}
                """.formatted(UUID.randomUUID(), now, paymentId, bookingId, suffix);

            // Simulation de Payment : publier deux fois le meme message sur Kafka.
            kafka.send(paymentTopic, bookingId.toString(), paymentJson).get(10, TimeUnit.SECONDS);
            kafka.send(paymentTopic, bookingId.toString(), paymentJson).get(10, TimeUnit.SECONDS);
            consumer.subscribe(List.of(paymentTopic));
            var listener = new PaymentSucceededListener(objectMapper, confirmation);
            int received = 0;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (received < 2 && System.nanoTime() < deadline) {
                for (var record : consumer.poll(Duration.ofMillis(500))) {
                    assertEquals(bookingId.toString(), record.key());
                    listener.onPaymentSucceeded(record.value());
                    received++;
                }
            }
            assertEquals(2, received);
            assertEquals("CONFIRMED", repository.findById(bookingId).orElseThrow().getStatus());
            assertEquals(1L, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM booking_outbox WHERE booking_id = ? AND event_type = 'BookingConfirmed'",
                    Long.class, bookingId).longValue());

            var publisher = new BookingConfirmedPublisher(jdbc, kafka, confirmedTopic,
                    "booking.expired", "booking.created", "booking.cancelled");
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> publisher.publishNext());
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> publisher.publishNext());

            // Simulation de Ticket : lecture du JSON brut, sans double deserialisation.
            consumer.subscribe(List.of(confirmedTopic));
            int confirmations = 0;
            deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (confirmations == 0 && System.nanoTime() < deadline) {
                for (var record : consumer.poll(Duration.ofMillis(500))) {
                    var json = objectMapper.readTree(record.value());
                    assertTrue(json.isObject());
                    assertEquals(bookingId.toString(), record.key());
                    assertEquals("BookingConfirmed", json.path("eventType").asString());
                    assertEquals(bookingId.toString(), json.path("payload").path("bookingId").asString());
                    var line = json.path("payload").path("lines").get(0);
                    assertEquals(lineId.toString(), line.path("bookingLineId").asString());
                    assertEquals(tierId.toString(), line.path("ticketTierId").asString());
                    assertEquals(2, line.path("quantity").asInt());
                    confirmations++;
                    System.out.println("Simulation Ticket - JSON recu : " + record.value());
                }
            }
            assertEquals(1, confirmations);
            assertTrue(consumer.poll(Duration.ofSeconds(2)).isEmpty());
            assertEquals(Boolean.TRUE, jdbc.queryForObject(
                    "SELECT published_at IS NOT NULL FROM booking_outbox WHERE booking_id = ? AND event_type = 'BookingConfirmed'",
                    Boolean.class, bookingId));
        } finally {
            producerFactory.destroy();
        }
    }

    @Autowired
    private com.ticketflow.bookingservice.service.EventCancellationService
            eventCancellationService;

    private UUID createSagaBooking(UUID eventId, Instant createdAt) {
        UUID bookingId = UUID.randomUUID();

        var quote = new BookingPricing.Quote(
                List.of(new BookingPricing.PricedLine(
                        UUID.randomUUID(),
                        2,
                        new BigDecimal("150.00")
                )),
                new BigDecimal("300.00"),
                "MAD"
        );

        var booking = new Booking(
                bookingId,
                UUID.randomUUID(),
                eventId,
                "saga-" + bookingId,
                quote,
                createdAt,
                createdAt.plusSeconds(900)
        );

        repository.saveAndFlush(booking);
        entityManager.clear();

        return bookingId;
    }

    private long sagaCount(String table, UUID cancellationId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM " + table
                        + " WHERE cancellation_id = ?",
                Long.class,
                cancellationId
        );
    }

    @Test
    void sagaCancelsConfirmedBookingAndRetainsRecipient() {
        UUID eventId = UUID.randomUUID();
        UUID cancellationId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        Instant now = Instant.parse("2030-06-01T10:00:00Z");

        UUID bookingId = createSagaBooking(eventId, now);

        confirmation.processPayment(
                bookingId,
                paymentId.toString(),
                now.plusSeconds(10),
                "33333333-3333-4333-8333-333333333333"
        );

        entityManager.clear();

        assertEquals("CONFIRMED",
                repository.findById(bookingId)
                        .orElseThrow().getStatus());

        assertTrue(eventCancellationService.register(
                cancellationId,
                eventId,
                "saga-confirmed",
                now.plusSeconds(20)
        ));

        assertTrue(eventCancellationService.cancelBooking(
                cancellationId,
                eventId,
                bookingId,
                now.plusSeconds(30)
        ));

        entityManager.clear();

        assertEquals("CANCELLED",
                repository.findById(bookingId)
                        .orElseThrow().getStatus());

        assertEquals(1L, sagaCount(
                "booking_event_cancellation_recipient",
                cancellationId
        ));

        assertEquals(1L, sagaCount(
                "booking_event_cancellation_refund",
                cancellationId
        ));

        assertEquals(0L, sagaCount(
                "booking_event_cancellation_pending_payment",
                cancellationId
        ));

        assertEquals(
                paymentId.toString(),
                jdbc.queryForObject("""
                        SELECT payment_reference
                        FROM booking_event_cancellation_refund
                        WHERE cancellation_id = ?
                          AND booking_id = ?
                        """, String.class, cancellationId, bookingId)
        );

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_outbox
                WHERE booking_id = ?
                  AND event_type = 'BookingCancelled'
                """, Long.class, bookingId));

        // A replay must not create another cancellation.
        assertFalse(eventCancellationService.cancelBooking(
                cancellationId,
                eventId,
                bookingId,
                now.plusSeconds(40)
        ));

        assertEquals(1L, sagaCount(
                "booking_event_cancellation_recipient",
                cancellationId
        ));

        assertEquals(1L, sagaCount(
                "booking_event_cancellation_refund",
                cancellationId
        ));

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_outbox
                WHERE booking_id = ?
                  AND event_type = 'BookingCancelled'
                """, Long.class, bookingId));
    }

    @Test
    void sagaCancelsPendingBookingWithoutRetainingRecipient() {
        UUID eventId = UUID.randomUUID();
        UUID cancellationId = UUID.randomUUID();
        Instant now = Instant.parse("2030-06-01T10:00:00Z");

        UUID bookingId = createSagaBooking(eventId, now);

        assertTrue(eventCancellationService.register(
                cancellationId,
                eventId,
                "saga-pending",
                now
        ));

        assertTrue(eventCancellationService.cancelBooking(
                cancellationId,
                eventId,
                bookingId,
                now.plusSeconds(10)
        ));

        entityManager.clear();

        assertEquals("CANCELLED",
                repository.findById(bookingId)
                        .orElseThrow().getStatus());

        assertEquals(0L, sagaCount(
                "booking_event_cancellation_recipient",
                cancellationId
        ));

        assertEquals(0L, sagaCount(
                "booking_event_cancellation_refund",
                cancellationId
        ));

        assertEquals(1L, sagaCount(
                "booking_event_cancellation_pending_payment",
                cancellationId
        ));

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_capacity_release
                WHERE booking_id = ?
                  AND released_at IS NULL
                """, Long.class, bookingId));

        UUID requestId = jdbc.queryForObject("""
                SELECT request_id
                FROM booking_event_cancellation_pending_payment
                WHERE cancellation_id = ?
                  AND booking_id = ?
                """, UUID.class, cancellationId, bookingId);

        assertNotNull(requestId);

        assertFalse(eventCancellationService.cancelBooking(
                cancellationId,
                eventId,
                bookingId,
                now.plusSeconds(20)
        ));

        assertEquals(requestId, jdbc.queryForObject("""
                SELECT request_id
                FROM booking_event_cancellation_pending_payment
                WHERE cancellation_id = ?
                  AND booking_id = ?
                """, UUID.class, cancellationId, bookingId));
    }

    @Test
    void sagaCannotCompleteBeforeCapacityRelease() {
        UUID eventId = UUID.randomUUID();
        UUID cancellationId = UUID.randomUUID();

        Instant now = Instant.parse("2030-06-01T10:00:00Z");
        UUID bookingId = createSagaBooking(eventId, now);

        assertTrue(eventCancellationService.register(
                cancellationId,
                eventId,
                "saga-release",
                now
        ));

        // Active booking prevents completion.
        assertFalse(eventCancellationService.completeCancellation(
                cancellationId,
                eventId,
                now
        ));

        assertTrue(eventCancellationService.cancelBooking(
                cancellationId,
                eventId,
                bookingId,
                now.plusSeconds(10)
        ));

        // Pending release also prevents completion.
        assertFalse(eventCancellationService.completeCancellation(
                cancellationId,
                eventId,
                now.plusSeconds(20)
        ));

        assertEquals(0L, sagaCount(
                "booking_event_cancellation_outbox",
                cancellationId
        ));

        // Simulate the acknowledgement from Event Service.
        var capacity = mock(BookingCapacity.class);

        var releaseService = new BookingExpirationService(
                repository, jdbc, capacity
        );

        assertTrue(releaseService.releaseExpiredBooking(bookingId));

        verify(capacity).release(eventId, bookingId);

        assertTrue(eventCancellationService.completeCancellation(
                cancellationId,
                eventId,
                now.plusSeconds(30)
        ));

        assertEquals(
                "COMPLETED",
                jdbc.queryForObject("""
                        SELECT status
                        FROM booking_event_cancellation
                        WHERE cancellation_id = ?
                        """, String.class, cancellationId)
        );

        assertEquals(1L, sagaCount(
                "booking_event_cancellation_outbox",
                cancellationId
        ));
    }


    @Test
    void sagaLatePaymentAfterCompletionNeverReconfirmsBooking() {
        UUID eventId = UUID.randomUUID();
        UUID cancellationId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        Instant now = Instant.parse("2030-06-01T10:00:00Z");
        UUID bookingId = createSagaBooking(eventId, now);

        assertTrue(eventCancellationService.register(
                cancellationId, eventId, "late-payment", now
        ));

        assertTrue(eventCancellationService.cancelBooking(
                cancellationId, eventId, bookingId,
                now.plusSeconds(10)
        ));

        var capacity = mock(BookingCapacity.class);

        var releaseService = new BookingExpirationService(
                repository, jdbc, capacity
        );

        assertTrue(releaseService.releaseExpiredBooking(bookingId));

        assertTrue(eventCancellationService.completeCancellation(
                cancellationId, eventId, now.plusSeconds(20)
        ));

        assertEquals(
                BookingConfirmationService.PaymentResult.REVIEW_REQUIRED,
                confirmation.processPayment(
                        bookingId, paymentId.toString(),
                        now.plusSeconds(30), "44444444-4444-4444-8444-444444444444"
                )
        );

        entityManager.clear();

        assertEquals("CANCELLED", repository.findById(bookingId)
                .orElseThrow().getStatus());

        assertEquals("LATE_PAYMENT", jdbc.queryForObject("""
                SELECT reason
                FROM booking_payment_review
                WHERE booking_id = ?
                  AND payment_reference = ?
                """, String.class, bookingId, paymentId.toString()));

        UUID requestId = jdbc.queryForObject("""
                SELECT request_id
                FROM booking_event_cancellation_refund
                WHERE cancellation_id = ?
                  AND booking_id = ?
                  AND payment_reference = ?
                """, UUID.class, cancellationId,
                bookingId, paymentId.toString());

        assertNotNull(requestId);

        confirmation.processPayment(
                bookingId, paymentId.toString(),
                now.plusSeconds(40), "44444444-4444-4444-8444-444444444444"
        );

        assertEquals(1L, sagaCount(
                "booking_event_cancellation_refund", cancellationId
        ));

        assertEquals(requestId, jdbc.queryForObject("""
                SELECT request_id
                FROM booking_event_cancellation_refund
                WHERE cancellation_id = ?
                  AND booking_id = ?
                  AND payment_reference = ?
                """, UUID.class, cancellationId,
                bookingId, paymentId.toString()));

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_payment_review
                WHERE booking_id = ?
                """, Long.class, bookingId));

        assertEquals(0L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_outbox
                WHERE booking_id = ?
                  AND event_type = 'BookingConfirmed'
                """, Long.class, bookingId));
    }

    @Test
    void sagaPaymentDuringCancellationCannotConfirmBooking() {
        UUID eventId = UUID.randomUUID();
        UUID cancellationId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        Instant now = Instant.parse("2030-06-01T10:00:00Z");
        UUID bookingId = createSagaBooking(eventId, now);

        assertTrue(eventCancellationService.register(
                cancellationId, eventId, "payment-during-saga", now
        ));

        assertEquals(
                BookingConfirmationService.PaymentResult.REVIEW_REQUIRED,
                confirmation.processPayment(
                        bookingId, paymentId.toString(),
                        now.plusSeconds(10), "55555555-5555-4555-8555-555555555555"
                )
        );

        entityManager.clear();

        assertEquals("PENDING_PAYMENT", repository.findById(bookingId)
                .orElseThrow().getStatus());

        assertEquals(1L, sagaCount(
                "booking_event_cancellation_refund", cancellationId
        ));

        assertTrue(eventCancellationService.cancelBooking(
                cancellationId, eventId, bookingId,
                now.plusSeconds(20)
        ));

        entityManager.clear();

        assertEquals("CANCELLED", repository.findById(bookingId)
                .orElseThrow().getStatus());

        assertEquals(0L, sagaCount(
                "booking_event_cancellation_recipient", cancellationId
        ));

        assertEquals(0L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_outbox
                WHERE booking_id = ?
                  AND event_type = 'BookingConfirmed'
                """, Long.class, bookingId));
    }

    @Test
    void sagaReplayOfOriginalPaymentDoesNotDuplicateRefund() {
        UUID eventId = UUID.randomUUID();
        UUID cancellationId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        Instant now = Instant.parse("2030-06-01T10:00:00Z");
        UUID bookingId = createSagaBooking(eventId, now);

        assertEquals(
                BookingConfirmationService.PaymentResult.CONFIRMED,
                confirmation.processPayment(
                        bookingId, paymentId.toString(),
                        now.plusSeconds(10), "66666666-6666-4666-8666-666666666666"
                )
        );

        assertTrue(eventCancellationService.register(
                cancellationId, eventId, "confirmed-refund",
                now.plusSeconds(20)
        ));

        assertTrue(eventCancellationService.cancelBooking(
                cancellationId, eventId, bookingId,
                now.plusSeconds(30)
        ));

        UUID requestId = jdbc.queryForObject("""
                SELECT request_id
                FROM booking_event_cancellation_refund
                WHERE cancellation_id = ?
                  AND booking_id = ?
                """, UUID.class, cancellationId, bookingId);

        assertEquals(
                BookingConfirmationService.PaymentResult.DUPLICATE,
                confirmation.processPayment(
                        bookingId, paymentId.toString(),
                        now.plusSeconds(40), "66666666-6666-4666-8666-666666666666"
                )
        );

        entityManager.clear();

        assertEquals("CANCELLED", repository.findById(bookingId)
                .orElseThrow().getStatus());

        assertEquals(1L, sagaCount(
                "booking_event_cancellation_refund", cancellationId
        ));

        assertEquals(requestId, jdbc.queryForObject("""
                SELECT request_id
                FROM booking_event_cancellation_refund
                WHERE cancellation_id = ?
                  AND booking_id = ?
                """, UUID.class, cancellationId, bookingId));

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_outbox
                WHERE booking_id = ?
                  AND event_type = 'BookingConfirmed'
                """, Long.class, bookingId));
    }

    @Test
    @SuppressWarnings("unchecked")
    void sagaCompensationPublisherPreservesRequestIdentityOnRetry()
            throws Exception {

        UUID eventId = UUID.randomUUID();
        UUID cancellationId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        Instant now = Instant.parse("2030-06-01T10:00:00Z");
        UUID bookingId = createSagaBooking(eventId, now);

        assertTrue(eventCancellationService.register(
                cancellationId, eventId, "publisher-test", now
        ));

        assertTrue(eventCancellationService.cancelBooking(
                cancellationId, eventId, bookingId,
                now.plusSeconds(10)
        ));

        confirmation.processPayment(
                bookingId, paymentId.toString(),
                now.plusSeconds(20), "44444444-4444-4444-8444-444444444444"
        );

        UUID refundRequestId = jdbc.queryForObject("""
                SELECT request_id
                FROM booking_event_cancellation_refund
                WHERE cancellation_id = ?
                """, UUID.class, cancellationId);

        UUID pendingRequestId = jdbc.queryForObject("""
                SELECT request_id
                FROM booking_event_cancellation_pending_payment
                WHERE cancellation_id = ?
                """, UUID.class, cancellationId);

        KafkaTemplate<String, String> kafka =
                mock(KafkaTemplate.class);

        String topic = "payment.refund.requested.test";

        when(kafka.send(
                org.mockito.ArgumentMatchers.eq(topic),
                org.mockito.ArgumentMatchers.eq(bookingId.toString()),
                org.mockito.ArgumentMatchers.anyString()
        )).thenReturn(
                CompletableFuture.failedFuture(
                        new IllegalStateException("Kafka unavailable")
                ),
                CompletableFuture.completedFuture(null),
                CompletableFuture.completedFuture(null)
        );

        var publisher =
                new com.ticketflow.bookingservice.service
                        .PaymentCompensationPublisher(
                                jdbc, kafka, objectMapper, topic
                        );

        assertThrows(IllegalStateException.class,
                publisher::publishRefund);

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_event_cancellation_refund
                WHERE request_id = ?
                  AND published_at IS NULL
                """, Long.class, refundRequestId));

        publisher.publishRefund();
        publisher.publishPendingPayment();

        // Both messages are acknowledged: no further publication.
        publisher.publishRefund();
        publisher.publishPendingPayment();

        var captor = org.mockito.ArgumentCaptor.forClass(String.class);

        verify(kafka, times(3)).send(
                org.mockito.ArgumentMatchers.eq(topic),
                org.mockito.ArgumentMatchers.eq(bookingId.toString()),
                captor.capture()
        );

        var values = captor.getAllValues();

        // First failed request and successful retry are identical.
        assertEquals(values.get(0), values.get(1));

        var refund = objectMapper.readTree(values.get(1));
        var pending = objectMapper.readTree(values.get(2));

        assertEquals("PaymentRefundRequested",
                refund.path("eventType").asText());

        assertEquals(1, refund.path("schemaVersion").asInt());

        assertEquals(refundRequestId.toString(),
                refund.path("eventId").asText());

        assertEquals(refundRequestId.toString(),
                refund.path("payload").path("requestId").asText());

        assertEquals(cancellationId.toString(),
                refund.path("payload").path("cancellationId").asText());

        assertEquals(paymentId.toString(),
                refund.path("payload").path("paymentId").asText());

        assertEquals(bookingId.toString(),
                refund.path("aggregateId").asText());

        assertEquals(bookingId.toString(),
                refund.path("payload").path("bookingId").asText());

        assertEquals("publisher-test",
                refund.path("correlationId").asText());

        assertEquals(pendingRequestId.toString(),
                pending.path("payload").path("requestId").asText());

        assertFalse(pending.path("payload").has("paymentId"));

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_event_cancellation_refund
                WHERE request_id = ?
                  AND published_at IS NOT NULL
                """, Long.class, refundRequestId));

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_event_cancellation_pending_payment
                WHERE request_id = ?
                  AND published_at IS NOT NULL
                """, Long.class, pendingRequestId));
    }


    @Test
    void latePaymentAfterExpirationEnqueuesRefundOnlyOnce() {
        assertOrdinaryLatePaymentRefund("EXPIRED");
    }

    @Test
    void latePaymentAfterIndividualCancellationEnqueuesRefundOnlyOnce() {
        assertOrdinaryLatePaymentRefund("CANCELLED");
    }

    private void assertOrdinaryLatePaymentRefund(String status) {

        Instant now = Instant.parse("2030-06-01T10:00:00Z");

        UUID eventId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        String correlationId = UUID.randomUUID().toString();

        UUID bookingId = createSagaBooking(eventId, now);

        jdbc.update(
                "UPDATE booking SET status = ? WHERE id = ?",
                status, bookingId
        );

        entityManager.clear();

        assertEquals(
                BookingConfirmationService.PaymentResult.REVIEW_REQUIRED,
                confirmation.processPayment(
                        bookingId,
                        paymentId.toString(),
                        now.plusSeconds(10),
                        correlationId
                )
        );

        UUID requestId = jdbc.queryForObject("""
                SELECT request_id
                FROM booking_late_payment_refund
                WHERE payment_id = ?
                """, UUID.class, paymentId);

        assertNotNull(requestId);

        assertEquals(
                BookingConfirmationService.PaymentResult.REVIEW_REQUIRED,
                confirmation.processPayment(
                        bookingId,
                        paymentId.toString(),
                        now.plusSeconds(20),
                        correlationId
                )
        );

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_late_payment_refund
                WHERE payment_id = ?
                """, Long.class, paymentId).longValue());

        assertEquals(requestId, jdbc.queryForObject("""
                SELECT request_id
                FROM booking_late_payment_refund
                WHERE payment_id = ?
                """, UUID.class, paymentId));

        assertEquals(correlationId, jdbc.queryForObject("""
                SELECT correlation_id
                FROM booking_late_payment_refund
                WHERE payment_id = ?
                """, String.class, paymentId));

        assertEquals(bookingId, jdbc.queryForObject("""
                SELECT booking_id
                FROM booking_late_payment_refund
                WHERE payment_id = ?
                """, UUID.class, paymentId));

        assertEquals(status,
                repository.findById(bookingId)
                        .orElseThrow().getStatus());

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_payment_review
                WHERE booking_id = ?
                AND payment_reference = ?
                AND reason = 'LATE_PAYMENT'
                """, Long.class, bookingId,
                paymentId.toString()).longValue());

        assertEquals(0L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_outbox
                WHERE booking_id = ?
                  AND event_type = 'BookingConfirmed'
                """, Long.class, bookingId).longValue());

        assertEquals(0L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_event_cancellation_refund
                WHERE booking_id = ?
                """, Long.class, bookingId).longValue());
    }

    private record LateRefundFixture(
            UUID bookingId,
            UUID paymentId,
            UUID requestId,
            String correlationId
    ) {}

    private LateRefundFixture seedLateRefundForPublisher() {

        Instant now = Instant.parse("2030-06-01T10:00:00Z");

        UUID bookingId = createSagaBooking(UUID.randomUUID(), now);
        UUID paymentId = UUID.randomUUID();
        String correlationId = UUID.randomUUID().toString();

        jdbc.update(
                "UPDATE booking SET status = 'EXPIRED' WHERE id = ?",
                bookingId
        );

        entityManager.clear();

        assertEquals(
                BookingConfirmationService.PaymentResult.REVIEW_REQUIRED,
                confirmation.processPayment(
                        bookingId,
                        paymentId.toString(),
                        now.plusSeconds(10),
                        correlationId
                )
        );

        UUID requestId = jdbc.queryForObject("""
                SELECT request_id
                FROM booking_late_payment_refund
                WHERE payment_id = ?
                """, UUID.class, paymentId);

        // Isolate this request from other fixtures in the test transaction.
        jdbc.update("""
                UPDATE booking_late_payment_refund
                SET published_at = created_at
                WHERE payment_id <> ?
                  AND published_at IS NULL
                """, paymentId);

        return new LateRefundFixture(
                bookingId, paymentId, requestId, correlationId
        );
    }

    private boolean lateRefundIsPublished(UUID requestId) {

        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT published_at IS NOT NULL
                FROM booking_late_payment_refund
                WHERE request_id = ?
                """, Boolean.class, requestId));
    }

    @Test
    @SuppressWarnings("unchecked")
    void lateRefundPublisherPublishesExpectedContractOnce() {

        var fixture = seedLateRefundForPublisher();

        KafkaTemplate<String, String> kafka =
                mock(KafkaTemplate.class);

        String topic = "payment.refund.requested";

        when(kafka.send(
                org.mockito.ArgumentMatchers.eq(topic),
                org.mockito.ArgumentMatchers.eq(
                        fixture.bookingId().toString()
                ),
                org.mockito.ArgumentMatchers.anyString()
        )).thenReturn(CompletableFuture.completedFuture(null));

        var publisher =
                new com.ticketflow.bookingservice.service.LatePaymentRefundPublisher(
                        jdbc, kafka, objectMapper, topic
                );

        assertFalse(lateRefundIsPublished(fixture.requestId()));

        publisher.publishNext();
        publisher.publishNext();

        var captor =
                org.mockito.ArgumentCaptor.forClass(String.class);

        verify(kafka, times(1)).send(
                org.mockito.ArgumentMatchers.eq(topic),
                org.mockito.ArgumentMatchers.eq(
                        fixture.bookingId().toString()
                ),
                captor.capture()
        );

        var envelope = objectMapper.readTree(captor.getValue());
        var payload = envelope.path("payload");

        assertEquals(
                fixture.requestId().toString(),
                envelope.path("eventId").asString()
        );

        assertEquals(
                "PaymentRefundRequested",
                envelope.path("eventType").asString()
        );

        assertEquals(1, envelope.path("schemaVersion").asInt());

        assertEquals(
                fixture.bookingId().toString(),
                envelope.path("aggregateId").asString()
        );

        assertEquals(
                fixture.correlationId(),
                envelope.path("correlationId").asString()
        );

        assertEquals(
                fixture.requestId().toString(),
                payload.path("requestId").asString()
        );

        assertEquals(
                fixture.bookingId().toString(),
                payload.path("bookingId").asString()
        );

        assertEquals(
                fixture.paymentId().toString(),
                payload.path("paymentId").asString()
        );

        assertEquals("LATE_PAYMENT", payload.path("reason").asString());

        assertFalse(payload.has("cancellationId"));

        assertTrue(lateRefundIsPublished(fixture.requestId()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void lateRefundPublisherRetriesWithSameRequestAndCorrelation() {

        var fixture = seedLateRefundForPublisher();

        KafkaTemplate<String, String> kafka =
                mock(KafkaTemplate.class);

        String topic = "payment.refund.requested";

        when(kafka.send(
                org.mockito.ArgumentMatchers.eq(topic),
                org.mockito.ArgumentMatchers.eq(
                        fixture.bookingId().toString()
                ),
                org.mockito.ArgumentMatchers.anyString()
        )).thenReturn(
                CompletableFuture.<SendResult<String, String>>failedFuture(
                        new IllegalStateException("Kafka unavailable")
                )
        ).thenReturn(CompletableFuture.completedFuture(null));

        var publisher =
                new com.ticketflow.bookingservice.service.LatePaymentRefundPublisher(
                        jdbc, kafka, objectMapper, topic
                );

        assertThrows(
                IllegalStateException.class,
                publisher::publishNext
        );

        assertFalse(lateRefundIsPublished(fixture.requestId()));

        publisher.publishNext();

        assertTrue(lateRefundIsPublished(fixture.requestId()));

        publisher.publishNext();

        var captor =
                org.mockito.ArgumentCaptor.forClass(String.class);

        verify(kafka, times(2)).send(
                org.mockito.ArgumentMatchers.eq(topic),
                org.mockito.ArgumentMatchers.eq(
                        fixture.bookingId().toString()
                ),
                captor.capture()
        );

        var messages = captor.getAllValues();

        assertEquals(
                objectMapper.readTree(messages.get(0)),
                objectMapper.readTree(messages.get(1))
        );

        var envelope = objectMapper.readTree(messages.get(1));

        assertEquals(
                fixture.requestId().toString(),
                envelope.path("eventId").asString()
        );

        assertEquals(
                fixture.correlationId(),
                envelope.path("correlationId").asString()
        );

        assertEquals(1L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_late_payment_refund
                WHERE payment_id = ?
                """, Long.class, fixture.paymentId()).longValue());
    }

    private PaymentRefundResultListener refundResultListener() {

        return new PaymentRefundResultListener(
                objectMapper,
                new PaymentRefundResultService(jdbc),
                "payment.refunded",
                "payment.refund.failed"
        );
    }

    private ConsumerRecord<String, String> refundResultRecord(
            LateRefundFixture fixture,
            UUID eventId,
            boolean failed,
            String failureCode
    ) {

        var payload = new java.util.HashMap<String, Object>();

        payload.put("requestId", fixture.requestId());
        payload.put("bookingId", fixture.bookingId());
        payload.put("paymentId", fixture.paymentId());

        if (failureCode != null) {
            payload.put("failureCode", failureCode);
        }

        var message = Map.of(
                "eventId", eventId,
                "eventType", failed
                        ? "PaymentRefundFailed"
                        : "PaymentRefunded",
                "schemaVersion", 1,
                "occurredAt", "2030-06-01T10:30:00Z",
                "aggregateId", fixture.bookingId(),
                "correlationId", fixture.correlationId(),
                "payload", payload
        );

        return new ConsumerRecord<>(
                failed ? "payment.refund.failed" : "payment.refunded",
                0,
                0L,
                fixture.bookingId().toString(),
                objectMapper.writeValueAsString(message)
        );
    }

    private long refundResultCount(UUID requestId) {

        return jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_payment_refund_result
                WHERE request_id = ?
                """, Long.class, requestId);
    }

    private String storedRefundStatus(UUID requestId) {

        return jdbc.queryForObject("""
                SELECT status
                FROM booking_payment_refund_result
                WHERE request_id = ?
                """, String.class, requestId);
    }

    @Test
    void refundSuccessIsPersistedIdempotently() {

        var fixture = seedLateRefundForPublisher();
        var listener = refundResultListener();
        UUID eventId = UUID.randomUUID();

        var message = refundResultRecord(
                fixture, eventId, false, null
        );

        listener.onRefundResult(message);
        listener.onRefundResult(message);

        // Equivalent success, even with another Kafka event ID.
        listener.onRefundResult(refundResultRecord(
                fixture, UUID.randomUUID(), false, null
        ));

        assertEquals(1L, refundResultCount(fixture.requestId()));

        assertEquals(
                "REFUNDED",
                storedRefundStatus(fixture.requestId())
        );

        assertEquals(eventId, jdbc.queryForObject("""
                SELECT event_id
                FROM booking_payment_refund_result
                WHERE request_id = ?
                """, UUID.class, fixture.requestId()));

        assertEquals(fixture.correlationId(), jdbc.queryForObject("""
                SELECT correlation_id
                FROM booking_payment_refund_result
                WHERE request_id = ?
                """, String.class, fixture.requestId()));

        assertEquals("EXPIRED",
                repository.findById(fixture.bookingId())
                        .orElseThrow().getStatus());
    }

    @Test
    void refundFailurePersistsCodeWithoutChangingBookingStatus() {

        var fixture = seedLateRefundForPublisher();
        var listener = refundResultListener();

        var message = refundResultRecord(
                fixture,
                UUID.randomUUID(),
                true,
                "REFUND_FAILED"
        );

        listener.onRefundResult(message);
        listener.onRefundResult(message);

        assertEquals(1L, refundResultCount(fixture.requestId()));

        assertEquals(
                "FAILED",
                storedRefundStatus(fixture.requestId())
        );

        assertEquals("REFUND_FAILED", jdbc.queryForObject("""
                SELECT failure_code
                FROM booking_payment_refund_result
                WHERE request_id = ?
                """, String.class, fixture.requestId()));

        assertEquals("EXPIRED",
                repository.findById(fixture.bookingId())
                        .orElseThrow().getStatus());
    }

    @Test
    void refundResultRejectsWrongKeyAndPayment() {

        var fixture = seedLateRefundForPublisher();
        var listener = refundResultListener();

        var message = refundResultRecord(
                fixture, UUID.randomUUID(), false, null
        );

        var wrongKey = new ConsumerRecord<>(
                message.topic(),
                0,
                0L,
                UUID.randomUUID().toString(),
                message.value()
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> listener.onRefundResult(wrongKey)
        );

        var wrongPayment = new LateRefundFixture(
                fixture.bookingId(),
                UUID.randomUUID(),
                fixture.requestId(),
                fixture.correlationId()
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> listener.onRefundResult(
                        refundResultRecord(
                                wrongPayment,
                                UUID.randomUUID(),
                                false,
                                null
                        )
                )
        );

        var wrongCorrelation = new LateRefundFixture(
                fixture.bookingId(),
                fixture.paymentId(),
                fixture.requestId(),
                UUID.randomUUID().toString()
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> listener.onRefundResult(
                        refundResultRecord(
                                wrongCorrelation,
                                UUID.randomUUID(),
                                false,
                                null
                        )
                )
        );

        assertEquals(0L, refundResultCount(fixture.requestId()));
    }

    @Test
    void refundResultForUnknownRequestIsRetryable() {

        var fixture = seedLateRefundForPublisher();
        var listener = refundResultListener();

        var unknown = new LateRefundFixture(
                fixture.bookingId(),
                fixture.paymentId(),
                UUID.randomUUID(),
                fixture.correlationId()
        );

        assertThrows(
                IllegalStateException.class,
                () -> listener.onRefundResult(
                        refundResultRecord(
                                unknown,
                                UUID.randomUUID(),
                                false,
                                null
                        )
                )
        );

        assertEquals(0L, refundResultCount(unknown.requestId()));
        assertEquals(0L, refundResultCount(fixture.requestId()));
    }

    @Test
    void contradictoryRefundFailureCannotOverwriteSuccess() {

        var fixture = seedLateRefundForPublisher();
        var listener = refundResultListener();

        listener.onRefundResult(
                refundResultRecord(
                        fixture,
                        UUID.randomUUID(),
                        false,
                        null
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> listener.onRefundResult(
                        refundResultRecord(
                                fixture,
                                UUID.randomUUID(),
                                true,
                                "REFUND_FAILED"
                        )
                )
        );

        assertEquals(1L, refundResultCount(fixture.requestId()));

        assertEquals(
                "REFUNDED",
                storedRefundStatus(fixture.requestId())
        );
    }

    @Test
    void collectiveRefundResultsTrackBothRequestsForOnePayment() {

        UUID eventId = UUID.randomUUID();
        UUID cancellationId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        String correlationId = UUID.randomUUID().toString();

        Instant now = Instant.parse("2030-06-01T10:00:00Z");

        UUID bookingId = createSagaBooking(eventId, now);

        assertTrue(eventCancellationService.register(
                cancellationId, eventId, correlationId, now
        ));

        assertTrue(eventCancellationService.cancelBooking(
                cancellationId, eventId, bookingId,
                now.plusSeconds(10)
        ));

        UUID pendingRequestId = jdbc.queryForObject("""
                SELECT request_id
                FROM booking_event_cancellation_pending_payment
                WHERE cancellation_id = ?
                  AND booking_id = ?
                """, UUID.class, cancellationId, bookingId);

        var resultService = new PaymentRefundResultService(jdbc);

        // Payment peut rembourser avant la reception
        // de PaymentSucceeded par Booking.
        var firstResult = new PaymentRefundResultService.RefundResult(
                UUID.randomUUID(),
                now.plusSeconds(15),
                pendingRequestId,
                bookingId,
                paymentId,
                cancellationId,
                correlationId,
                PaymentRefundResultService.Status.REFUNDED,
                null
        );

        assertTrue(resultService.recordResult(firstResult));
        assertFalse(resultService.recordResult(firstResult));

        assertEquals(
                BookingConfirmationService.PaymentResult.REVIEW_REQUIRED,
                confirmation.processPayment(
                        bookingId,
                        paymentId.toString(),
                        now.plusSeconds(20),
                        UUID.randomUUID().toString()
                )
        );

        UUID refundRequestId = jdbc.queryForObject("""
                SELECT request_id
                FROM booking_event_cancellation_refund
                WHERE cancellation_id = ?
                  AND booking_id = ?
                """, UUID.class, cancellationId, bookingId);

        assertNotEquals(pendingRequestId, refundRequestId);

        // Payment renvoie le resultat du remboursement existant
        // pour la deuxieme demande.
        var secondResult = new PaymentRefundResultService.RefundResult(
                UUID.randomUUID(),
                now.plusSeconds(30),
                refundRequestId,
                bookingId,
                paymentId,
                cancellationId,
                correlationId,
                PaymentRefundResultService.Status.REFUNDED,
                null
        );

        assertTrue(resultService.recordResult(secondResult));
        assertFalse(resultService.recordResult(secondResult));

        assertEquals(2L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_payment_refund_result
                WHERE booking_id = ?
                  AND payment_id = ?
                  AND status = 'REFUNDED'
                """, Long.class, bookingId, paymentId));

        entityManager.clear();

        assertEquals("CANCELLED",
                repository.findById(bookingId)
                        .orElseThrow().getStatus());

        assertEquals(0L, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM booking_outbox
                WHERE booking_id = ?
                  AND event_type = 'BookingConfirmed'
                """, Long.class, bookingId));
    }
}
