ALTER TABLE booking_attempt
    ADD COLUMN release_event_id UUID,
    ADD COLUMN released_at TIMESTAMP WITH TIME ZONE;