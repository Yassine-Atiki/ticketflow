package com.ticketflow.paymentservice.repos;

import com.ticketflow.paymentservice.entities.PaymentOutbox;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PaymentOutboxRepo extends JpaRepository<PaymentOutbox, UUID> {

    @Query(value = """
            SELECT *
            FROM payment_outbox
            WHERE published_at IS NULL
            ORDER BY created_at, event_id
            LIMIT 1
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<PaymentOutbox> lockNextUnpublished();
}
