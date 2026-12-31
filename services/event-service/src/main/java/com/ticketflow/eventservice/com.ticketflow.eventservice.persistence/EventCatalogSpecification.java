package com.ticketflow.eventservice.persistence;

import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class EventCatalogSpecification {

    private EventCatalogSpecification() {
    }

    public static Specification<Event> publishedMatching(
            String q,
            Long categoryId,
            Long venueId,
            String city,
            Instant startFrom,
            Instant startBefore
    ) {
        return (event, query, criteria) -> {
            List<Predicate> filters = new ArrayList<>();
            filters.add(criteria.equal(event.get("status"), "PUBLISHED"));
            filters.add(criteria.isNull(event.get("archivedAt")));

            if (q != null && !q.isBlank()) {
                String keyword = q.strip().toLowerCase(Locale.ROOT)
                        .replace("!", "!!")
                        .replace("%", "!%")
                        .replace("_", "!_");
                String pattern = "%" + keyword + "%";

                filters.add(criteria.or(
                        criteria.like(criteria.lower(event.get("title")), pattern, '!'),
                        criteria.like(criteria.lower(event.get("description")), pattern, '!')
                ));
            }

            if (categoryId != null) {
                filters.add(criteria.equal(
                        event.get("category").get("id"), categoryId
                ));
            }

            if (venueId != null) {
                filters.add(criteria.equal(
                        event.get("venue").get("id"), venueId
                ));
            }

            if (city != null && !city.isBlank()) {
                filters.add(criteria.equal(
                        criteria.lower(event.get("venue").get("city")),
                        city.strip().toLowerCase(Locale.ROOT)
                ));
            }

            if (startFrom != null) {
                filters.add(criteria.greaterThanOrEqualTo(
                        event.<Instant>get("startDate"), startFrom
                ));
            }

            if (startBefore != null) {
                filters.add(criteria.lessThan(
                        event.<Instant>get("startDate"), startBefore
                ));
            }

            return criteria.and(filters.toArray(Predicate[]::new));
        };
    }
    public static Specification<Event> minimumPriceBetween(BigDecimal min, BigDecimal max) {
        return (event, query, criteria) -> {
            var prices = query.subquery(BigDecimal.class);
            var tier = prices.from(TicketTier.class);
            prices.select(criteria.least(tier.<BigDecimal>get("price")))
                    .where(criteria.equal(tier.get("event"), event));

            List<Predicate> filters = new ArrayList<>();
            if (min != null) {
                filters.add(criteria.greaterThanOrEqualTo(prices, min));
            }
            if (max != null) {
                filters.add(criteria.lessThanOrEqualTo(prices, max));
            }
            return criteria.and(filters.toArray(Predicate[]::new));
        };
    }
}
