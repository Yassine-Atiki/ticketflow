package com.ticketflow.bookingservice.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PaymentRefundResultContractTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    private final PaymentRefundResultService service =
            new PaymentRefundResultService(jdbc);

    @Test
    void rejectsSuccessfulRefundWithoutPaymentId() {
        assertThrows(
                IllegalArgumentException.class,
                () -> service.recordResult(
                        result(null,
                                PaymentRefundResultService.Status.REFUNDED,
                                null)
                )
        );

        verifyNoInteractions(jdbc);
    }

    @Test
    void rejectsFailedRefundWithoutPaymentId() {
        assertThrows(
                IllegalArgumentException.class,
                () -> service.recordResult(
                        result(null,
                                PaymentRefundResultService.Status.FAILED,
                                "REFUND_FAILED")
                )
        );

        verifyNoInteractions(jdbc);
    }

    @Test
    void rejectsUnknownRefundRequest() {
        var exception = assertThrows(
                IllegalStateException.class,
                () -> service.recordResult(
                        result(UUID.randomUUID(),
                                PaymentRefundResultService.Status.REFUNDED,
                                null)
                )
        );

        assertEquals("Refund request not found.", exception.getMessage());
    }

    private PaymentRefundResultService.RefundResult result(
            UUID paymentId,
            PaymentRefundResultService.Status status,
            String failureCode
    ) {
        return new PaymentRefundResultService.RefundResult(
                UUID.randomUUID(),
                Instant.now(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                paymentId,
                null,
                UUID.randomUUID().toString(),
                status,
                failureCode
        );
    }
}
