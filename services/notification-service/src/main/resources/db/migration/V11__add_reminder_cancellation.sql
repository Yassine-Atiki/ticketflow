-- V11 : allows event cancellation to neutralise all pending reminders for a given event.
-- A reminder whose delivery has already started (first_delivery_started_at IS NOT NULL)
-- is intentionally left in its current status: its delivery window will naturally expire.
-- A reminder already in a terminal status (SENT, SKIPPED, FAILED, REVIEW_REQUIRED)
-- is unaffected.

ALTER TABLE event_reminder
    ADD COLUMN IF NOT EXISTS cancelled_at TIMESTAMP WITH TIME ZONE;

-- Note: a partial WHERE index is omitted here because H2 does not support it;
-- the full index on (event_id, status) is sufficient for the expected workload.
CREATE INDEX IF NOT EXISTS event_reminder_event_status_idx
    ON event_reminder (event_id, status);
