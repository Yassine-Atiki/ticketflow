ALTER TABLE booking
    ADD CONSTRAINT uq_booking_payment_reference
    UNIQUE (payment_reference);

CREATE TABLE booking_payment_owner (
    payment_reference VARCHAR(100) PRIMARY KEY,
    booking_id UUID NOT NULL REFERENCES booking(id)
);

CREATE INDEX idx_booking_payment_owner_booking
    ON booking_payment_owner(booking_id);

INSERT INTO booking_payment_owner (
    payment_reference,
    booking_id
)
SELECT payment_reference, id
FROM booking
WHERE payment_reference IS NOT NULL

UNION

SELECT payment_reference, booking_id
FROM booking_payment_review

UNION

SELECT payment_reference, booking_id
FROM booking_event_cancellation_refund;
