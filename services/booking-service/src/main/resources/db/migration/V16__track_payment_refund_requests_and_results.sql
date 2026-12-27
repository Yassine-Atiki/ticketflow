CREATE TABLE booking_late_payment_refund (
    request_id UUID PRIMARY KEY,
    booking_id UUID NOT NULL REFERENCES booking(id),
    payment_id UUID NOT NULL UNIQUE,
    correlation_id VARCHAR(36) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    published_at TIMESTAMP WITH TIME ZONE,

    CONSTRAINT chk_late_refund_correlation
        CHECK (
            correlation_id ~ '^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$'
        )
);

CREATE INDEX idx_late_payment_refund_pending
    ON booking_late_payment_refund(created_at)
    WHERE published_at IS NULL;

CREATE INDEX idx_late_payment_refund_booking
    ON booking_late_payment_refund(booking_id);

CREATE TABLE booking_payment_refund_result (
    request_id UUID NOT NULL,
    payment_id UUID NOT NULL,
    event_id UUID NOT NULL UNIQUE,
    booking_id UUID NOT NULL REFERENCES booking(id),
    cancellation_id UUID
        REFERENCES booking_event_cancellation(cancellation_id),
    correlation_id VARCHAR(100) NOT NULL,
    status VARCHAR(20) NOT NULL,
    failure_code VARCHAR(100),
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL,
    received_at TIMESTAMP WITH TIME ZONE NOT NULL,

    PRIMARY KEY (request_id, payment_id),

    CONSTRAINT chk_payment_refund_result_status
        CHECK (status IN ('REFUNDED', 'FAILED')),

    CONSTRAINT chk_payment_refund_result_failure
        CHECK (
            (status = 'REFUNDED' AND failure_code IS NULL)
            OR
            (status = 'FAILED' AND failure_code IS NOT NULL
                AND length(trim(failure_code)) > 0)
        ),

    CONSTRAINT chk_payment_refund_result_correlation
        CHECK (length(trim(correlation_id)) > 0)
);

CREATE INDEX idx_payment_refund_result_booking
    ON booking_payment_refund_result(booking_id);

CREATE INDEX idx_payment_refund_result_payment
    ON booking_payment_refund_result(payment_id);

CREATE INDEX idx_payment_refund_result_status
    ON booking_payment_refund_result(status);
