ALTER TABLE booking_attempt ADD COLUMN hold_event_id UUID;

CREATE TABLE booking_payment_review (
    booking_id UUID NOT NULL REFERENCES booking(id),
    payment_reference VARCHAR(100) NOT NULL,
    reason VARCHAR(40) NOT NULL,
    received_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (booking_id, payment_reference)
);