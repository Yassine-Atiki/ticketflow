package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.dto.CreateBookingRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class BookingCreationRules {

    private final int maxQuantityPerOrder;

    public BookingCreationRules(
            @Value("${booking.max-quantity-per-order:10}") int maxQuantityPerOrder
    ) {
        this.maxQuantityPerOrder = maxQuantityPerOrder;
    }

    public void validate(CreateBookingRequest request) {
        long totalQuantity = request.lines().stream()
                .mapToLong(CreateBookingRequest.Line::quantity)
                .sum();

        if (totalQuantity > maxQuantityPerOrder) {
            throw new Violation(
                    "QUANTITY_LIMIT_EXCEEDED",
                    "La commande est limitée à " + maxQuantityPerOrder + " places."
            );
        }

        long distinctTiers = request.lines().stream()
                .map(CreateBookingRequest.Line::ticketTierId)
                .distinct()
                .count();

        if (distinctTiers != request.lines().size()) {
            throw new Violation(
                    "VALIDATION_ERROR",
                    "Chaque catégorie de billet doit apparaître sur une seule ligne."
            );
        }
    }

    public static final class Violation extends RuntimeException {

        private final String code;

        public Violation(String code, String message) {
            super(message);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }
}