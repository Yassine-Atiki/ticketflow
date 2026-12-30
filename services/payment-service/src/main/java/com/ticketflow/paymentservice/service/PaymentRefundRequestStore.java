package com.ticketflow.paymentservice.service;

import com.ticketflow.paymentservice.entities.PaymentRefundRequest;
import com.ticketflow.paymentservice.repos.PaymentRefundRequestRepo;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentRefundRequestStore {

    private final PaymentRefundRequestRepo requests;

    public PaymentRefundRequestStore(PaymentRefundRequestRepo requests) {
        this.requests = requests;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public PaymentRefundRequest insert(PaymentRefundRequest request) {
        return requests.saveAndFlush(request);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<PaymentRefundRequest> find(UUID requestId) {
        return requests.findById(requestId);
    }
}
