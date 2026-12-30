package com.ticketflow.paymentservice.service;

import com.ticketflow.paymentservice.entities.Payment;
import com.ticketflow.paymentservice.repos.PaymentRepo;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentIdempotentWriter {

    private final PaymentRepo repo;

    public PaymentIdempotentWriter(PaymentRepo repo) {
        this.repo = repo;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Payment insert(Payment payment) {
        return repo.saveAndFlush(payment);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<Payment> findByIdempotencyKey(String idempotencyKey) {
        return repo.findByIdempotencyKey(idempotencyKey);
    }
}
