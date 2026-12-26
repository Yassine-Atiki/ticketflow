package com.ticketflow.ticketservice.api;

import com.ticketflow.ticketservice.entity.TicketStatus;
import com.ticketflow.ticketservice.service.TicketQueryService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.server.ResponseStatusException;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/me/tickets")
public class TicketController {
    private final TicketQueryService queryService;

    public TicketController(TicketQueryService queryService) {
        this.queryService = queryService;
    }

    @GetMapping
    public TicketPage listMine(@AuthenticationPrincipal Jwt jwt,
                               @RequestParam(defaultValue = "0") @Min(0) int page,
                               @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
                               @RequestParam(required = false) TicketStatus status) {
        return queryService.listMine(jwt.getSubject(), page, size, status);
    }

    @GetMapping("/{ticketId}")
    public ResponseEntity<MyTicketDetail> getMine(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID ticketId
    ) {
        MyTicketDetail detail = queryService.findMine(ticketId, jwt.getSubject())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Ticket introuvable"));

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(detail);
    }
}
