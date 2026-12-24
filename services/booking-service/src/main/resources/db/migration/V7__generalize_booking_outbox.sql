ALTER TABLE booking_confirmation_outbox RENAME TO booking_outbox;

ALTER TABLE booking_outbox
    ADD COLUMN event_type VARCHAR(50) NOT NULL DEFAULT 'BookingConfirmed';

ALTER TABLE booking_outbox
DROP CONSTRAINT booking_confirmation_outbox_booking_id_key,
    ADD CONSTRAINT uq_booking_outbox_booking_event UNIQUE (booking_id, event_type);

ALTER TABLE booking_outbox
    ALTER COLUMN event_type DROP DEFAULT;