CREATE TABLE event_reminder (
    booking_id UUID NOT NULL,
    customer_id UUID NOT NULL,
    event_id UUID NOT NULL,
    event_start TIMESTAMP WITH TIME ZONE NOT NULL,
    due_at TIMESTAMP WITH TIME ZONE NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'SCHEDULED',
    PRIMARY KEY (booking_id, event_start),
    CHECK (due_at < event_start)
);

CREATE INDEX event_reminder_due_idx ON event_reminder (status, due_at);
