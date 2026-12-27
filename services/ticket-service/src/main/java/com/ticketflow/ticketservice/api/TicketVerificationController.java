package com.ticketflow.ticketservice.api;

import com.ticketflow.ticketservice.service.TicketVerificationService;
import com.ticketflow.ticketservice.service.TicketCheckInService;
import com.ticketflow.ticketservice.service.TicketCheckInAvailability;
import com.ticketflow.ticketservice.security.TicketVerificationRateLimit;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import java.util.UUID;

@RestController
public class TicketVerificationController {
    private final TicketVerificationService service;
    private final TicketCheckInService checkInService;
    private final TicketVerificationRateLimit rateLimit;
    private final TicketCheckInAvailability checkInAvailability;

    public TicketVerificationController(TicketVerificationService service, TicketVerificationRateLimit rateLimit,
                                        TicketCheckInService checkInService,
                                        TicketCheckInAvailability checkInAvailability) {
        this.service = service;
        this.rateLimit = rateLimit;
        this.checkInService = checkInService;
        this.checkInAvailability = checkInAvailability;
    }

    @PostMapping("/api/v1/tickets/verify")
    public ResponseEntity<?> verify(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody VerifyTicketRequest request) {
        int retryAfter = rateLimit.retryAfterSeconds(jwt.getSubject());
        if (retryAfter > 0) {
            return tooManyRequests(retryAfter);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.verify(request.controlCode()));
    }

    @PostMapping("/api/v1/tickets/check-in")
    public ResponseEntity<?> checkIn(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody VerifyTicketRequest request) {
        checkInAvailability.requireAvailable();
        int retryAfter = rateLimit.retryAfterSeconds(jwt.getSubject());
        if (retryAfter > 0) {
            return tooManyRequests(retryAfter);
        }
        UUID correlationId = UUID.randomUUID();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("X-Correlation-Id", correlationId.toString())
                .body(checkInService.checkIn(request.controlCode(), jwt.getSubject(), correlationId));
    }

    private ResponseEntity<ProblemDetail> tooManyRequests(int retryAfter) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .header(HttpHeaders.RETRY_AFTER, Integer.toString(retryAfter))
                .cacheControl(CacheControl.noStore())
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, "Limite de vérifications atteinte"));
    }

    public record VerifyTicketRequest(@NotBlank @Size(min = 32, max = 256) String controlCode) {
        @Override
        public String toString() {
            return "VerifyTicketRequest[controlCode=masqué]";
        }
    }
}
