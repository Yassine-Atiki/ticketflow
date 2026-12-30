CREATE TABLE booking_event_cancellation_pending_payment (
    cancellation_id UUID NOT NULL
        REFERENCES booking_event_cancellation(cancellation_id),
    booking_id UUID NOT NULL REFERENCES booking(id),
    request_id UUID NOT NULL UNIQUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    published_at TIMESTAMP WITH TIME ZONE,

    PRIMARY KEY (cancellation_id, booking_id)
);

CREATE INDEX idx_cancellation_pending_payment_unpublished
    ON booking_event_cancellation_pending_payment(created_at)
    WHERE published_at IS NULL;