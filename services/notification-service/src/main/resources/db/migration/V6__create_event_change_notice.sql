CREATE TABLE event_change_notice (
    change_id UUID NOT NULL,
    booking_id UUID NOT NULL,
    customer_id UUID NOT NULL,
    event_id UUID NOT NULL,
    subject TEXT NOT NULL,
    body TEXT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    attempt_count INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    first_delivery_started_at TIMESTAMP WITH TIME ZONE,
    PRIMARY KEY (change_id, booking_id)
);

CREATE INDEX event_change_notice_pending_idx ON event_change_notice (status, next_attempt_at);
