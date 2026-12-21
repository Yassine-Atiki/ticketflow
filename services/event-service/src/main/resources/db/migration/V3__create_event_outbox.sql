CREATE TABLE event_outbox (
    event_id UUID PRIMARY KEY,
    sequence_id BIGINT GENERATED ALWAYS AS IDENTITY UNIQUE NOT NULL,
    aggregate_id UUID NOT NULL,
    event_type VARCHAR(50) NOT NULL,
    payload JSONB NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    published_at TIMESTAMP WITH TIME ZONE
);

CREATE INDEX idx_event_outbox_pending ON event_outbox (sequence_id) WHERE published_at IS NULL;
CREATE INDEX idx_event_outbox_aggregate_pending ON event_outbox (aggregate_id, sequence_id) WHERE published_at IS NULL;
