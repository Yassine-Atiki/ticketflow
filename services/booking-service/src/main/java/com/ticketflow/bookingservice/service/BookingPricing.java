package com.ticketflow.bookingservice.service;

import com.ticketflow.bookingservice.dto.CreateBookingRequest;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class BookingPricing {

    public Quote calculate(CreateBookingRequest request, Map<UUID, TierPrice> prices) {
        List<PricedLine> lines = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        String currency = null;

        for (var line : request.lines()) {
            TierPrice price = prices.get(line.ticketTierId());

            if (price == null) {
                throw new BookingCreationRules.Violation(
                        "EVENT_NOT_BOOKABLE",
                        "Une catégorie demandée est indisponible pour cet événement."
                );
            }

            if (currency == null) {
                currency = price.currency();
            } else if (!currency.equals(price.currency())) {
                throw new BookingCreationRules.Violation(
                        "EVENT_NOT_BOOKABLE",
                        "Les catégories demandées doivent utiliser la même devise."
                );
            }

            lines.add(new PricedLine(
                    line.ticketTierId(), line.quantity(), price.amount()
            ));
            total = total.add(price.amount().multiply(BigDecimal.valueOf(line.quantity())));
        }

        return new Quote(List.copyOf(lines), total, currency);
    }

    public record TierPrice(BigDecimal amount, String currency) {}

    public record PricedLine(UUID ticketTierId, int quantity, BigDecimal unitPriceSnapshot) {}

    public record Quote(List<PricedLine> lines, BigDecimal totalAmount, String currency) {}
}