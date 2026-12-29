CREATE TABLE booking_event_cancellation_refund (
    cancellation_id UUID NOT NULL
        REFERENCES booking_event_cancellation(cancellation_id),
    booking_id UUID NOT NULL REFERENCES booking(id),
    payment_reference VARCHAR(100) NOT NULL,
    request_id UUID NOT NULL UNIQUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    published_at TIMESTAMP WITH TIME ZONE,

    PRIMARY KEY (cancellation_id, booking_id, payment_reference)
);

CREATE INDEX idx_event_cancellation_refund_pending
    ON booking_event_cancellation_refund(created_at)
    WHERE published_at IS NULL;
