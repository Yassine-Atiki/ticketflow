CREATE TABLE booking_event_cancellation_outbox (
    event_id UUID PRIMARY KEY,
    cancellation_id UUID NOT NULL
        REFERENCES booking_event_cancellation(cancellation_id),
    aggregate_id UUID NOT NULL,
    event_type VARCHAR(50) NOT NULL,
    correlation_id VARCHAR(100) NOT NULL,
    payload JSONB NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    published_at TIMESTAMP WITH TIME ZONE,

    CONSTRAINT uq_event_cancellation_outbox
        UNIQUE (cancellation_id, event_type)
);

CREATE INDEX idx_event_cancellation_outbox_pending
    ON booking_event_cancellation_outbox(created_at)
    WHERE published_at IS NULL;

CREATE INDEX idx_booking_event_status
    ON booking(event_id, status);

CREATE INDEX idx_booking_attempt_hold_event
    ON booking_attempt(hold_event_id);

CREATE INDEX idx_booking_capacity_release_event
    ON booking_capacity_release(event_id, released_at);
