package com.ticketflow.ticketservice.api;

import com.ticketflow.ticketservice.service.TicketVerificationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class TicketVerificationController {
    private final TicketVerificationService service;

    public TicketVerificationController(TicketVerificationService service) {
        this.service = service;
    }

    @PostMapping("/api/v1/tickets/verify")
    public ResponseEntity<TicketVerification> verify(@Valid @RequestBody VerifyTicketRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.verify(request.controlCode()));
    }

    public record VerifyTicketRequest(@NotBlank @Size(min = 32, max = 256) String controlCode) {
        @Override
        public String toString() {
            return "VerifyTicketRequest[controlCode=masqué]";
        }
    }
}
