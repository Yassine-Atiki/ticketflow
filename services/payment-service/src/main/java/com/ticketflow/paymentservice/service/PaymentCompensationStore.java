package com.ticketflow.paymentservice.service;

import com.ticketflow.paymentservice.entities.PaymentBookingCompensation;
import com.ticketflow.paymentservice.repos.PaymentBookingCompensationRepo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentCompensationStore {

    private final PaymentBookingCompensationRepo compensations;

    public PaymentCompensationStore(PaymentBookingCompensationRepo compensations) {
        this.compensations = compensations;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void remember(PaymentBookingCompensation compensation) {
        if (compensations.existsById(compensation.getBookingId())) {
            return;
        }
        compensations.saveAndFlush(compensation);
    }
}
