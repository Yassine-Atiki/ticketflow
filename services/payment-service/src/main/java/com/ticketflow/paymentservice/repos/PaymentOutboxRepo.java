package com.ticketflow.paymentservice.repos;

import com.ticketflow.paymentservice.entities.PaymentOutbox;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PaymentOutboxRepo extends JpaRepository<PaymentOutbox, UUID> {

    @Query("""
            select o from PaymentOutbox o
            where o.publishedAt is null
            order by o.createdAt, o.eventId
            """)
    java.util.List<PaymentOutbox> findUnpublished();

    Optional<PaymentOutbox> findFirstByPublishedAtIsNullOrderByCreatedAtAscEventIdAsc();
}
