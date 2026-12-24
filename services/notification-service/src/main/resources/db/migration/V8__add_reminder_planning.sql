ALTER TABLE notification_request
    ADD COLUMN booking_confirmed_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE notification_request
    ADD COLUMN reminder_plan_status VARCHAR(16)
        NOT NULL DEFAULT 'NO_TIMESTAMP';

ALTER TABLE notification_request
    ADD COLUMN reminder_plan_attempt_count INTEGER
        NOT NULL DEFAULT 0;

ALTER TABLE notification_request
    ADD COLUMN reminder_plan_next_attempt_at
        TIMESTAMP WITH TIME ZONE;

CREATE INDEX notification_reminder_plan_idx
    ON notification_request (
        reminder_plan_status,
        reminder_plan_next_attempt_at
    );