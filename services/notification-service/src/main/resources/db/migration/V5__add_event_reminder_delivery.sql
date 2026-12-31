ALTER TABLE event_reminder ADD COLUMN attempt_count INTEGER NOT NULL DEFAULT 0;
ALTER TABLE event_reminder ADD COLUMN next_attempt_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE event_reminder ADD COLUMN first_delivery_started_at TIMESTAMP WITH TIME ZONE;
