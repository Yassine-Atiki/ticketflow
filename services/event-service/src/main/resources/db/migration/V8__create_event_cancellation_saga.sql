ALTER TABLE event DROP CONSTRAINT event_status_check;
ALTER TABLE event ADD CONSTRAINT event_status_check CHECK (status IN ('DRAFT', 'PUBLISHED', 'CLOSED', 'CANCELLATION_PENDING', 'CANCELLED'));
CREATE TABLE event_cancellation_saga (
    event_id UUID PRIMARY KEY REFERENCES event(id),
    cancellation_id UUID NOT NULL UNIQUE,
    correlation_id VARCHAR(100) NOT NULL,
    started_at TIMESTAMP WITH TIME ZONE NOT NULL,
    completed_at TIMESTAMP WITH TIME ZONE
);
