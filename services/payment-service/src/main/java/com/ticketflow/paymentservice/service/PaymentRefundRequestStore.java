package com.ticketflow.paymentservice.service;

import com.ticketflow.paymentservice.entities.PaymentRefundRequest;
import com.ticketflow.paymentservice.repos.PaymentRefundRequestRepo;
import jakarta.persistence.EntityManager;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentRefundRequestStore {

    private final PaymentRefundRequestRepo requests;
    private final EntityManager entityManager;

    public PaymentRefundRequestStore(PaymentRefundRequestRepo requests, EntityManager entityManager) {
        this.requests = requests;
        this.entityManager = entityManager;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public PaymentRefundRequest insert(PaymentRefundRequest request) {
        PaymentRefundRequest existing = entityManager.find(PaymentRefundRequest.class, request.getRequestId());
        if (existing != null) {
            return existing;
        }
        entityManager.persist(request);
        entityManager.flush();
        return request;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<PaymentRefundRequest> find(UUID requestId) {
        return requests.findById(requestId);
    }
}
