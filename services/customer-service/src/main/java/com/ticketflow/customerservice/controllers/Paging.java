package com.ticketflow.customerservice.controllers;

import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;

/** Bounded pagination: the body stays a JSON array, the total goes in X-Total-Count. */
final class Paging {

    private static final int MAX_SIZE = 100;
    private static final int MAX_PAGE = 100_000;

    private Paging() {
    }

    static Pageable of(int page, int size, String... sort) {
        return PageRequest.of(Math.clamp(page, 0, MAX_PAGE), Math.clamp(size, 1, MAX_SIZE), Sort.by(sort));
    }

    static <T> ResponseEntity<List<T>> response(Page<?> page, List<T> content) {
        return ResponseEntity.ok()
                .header("X-Total-Count", String.valueOf(page.getTotalElements()))
                .body(content);
    }
}
