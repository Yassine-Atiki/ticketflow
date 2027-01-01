ALTER TABLE payment_refund_requests
    ADD COLUMN IF NOT EXISTS requested_payment_id UUID;

UPDATE payment_refund_requests
SET requested_payment_id = payment_id
WHERE requested_payment_id IS NULL
  AND payment_id IS NOT NULL;
