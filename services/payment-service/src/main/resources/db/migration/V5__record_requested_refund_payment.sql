ALTER TABLE payment_refund_requests
    ADD COLUMN IF NOT EXISTS requested_payment_recorded BOOLEAN;

-- V4 copied payment_id into requested_payment_id. Historical rows may have
-- received a null paymentId that Payment resolved later, so the original
-- identifier is unknown and must not be treated as the recorded request.
UPDATE payment_refund_requests
SET requested_payment_recorded = FALSE
WHERE requested_payment_recorded IS NULL;

ALTER TABLE payment_refund_requests
    ALTER COLUMN requested_payment_recorded SET DEFAULT TRUE;

ALTER TABLE payment_refund_requests
    ALTER COLUMN requested_payment_recorded SET NOT NULL;
