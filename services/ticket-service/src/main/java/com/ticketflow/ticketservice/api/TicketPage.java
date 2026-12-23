package com.ticketflow.ticketservice.api;

import java.util.List;

public record TicketPage(List<TicketSummary> items, int page, int size,
                         long totalElements, int totalPages) {
}
