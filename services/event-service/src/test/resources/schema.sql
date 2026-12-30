CREATE TABLE IF NOT EXISTS event_outbox (event_id UUID PRIMARY KEY, sequence_id BIGINT GENERATED ALWAYS AS IDENTITY UNIQUE NOT NULL, aggregate_id UUID NOT NULL, event_type VARCHAR(50) NOT NULL, payload JSON NOT NULL, created_at TIMESTAMP WITH TIME ZONE NOT NULL, published_at TIMESTAMP WITH TIME ZONE);

CREATE TABLE IF NOT EXISTS event_audit_log (
    id UUID PRIMARY KEY,
    actor VARCHAR(255) NOT NULL,
    action VARCHAR(64) NOT NULL,
    resource_id VARCHAR(64) NOT NULL,
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL,
    correlation_id VARCHAR(36) NOT NULL,
    old_values TEXT,
    new_values TEXT
);

CREATE TABLE IF NOT EXISTS event_cancellation_saga (event_id UUID PRIMARY KEY, cancellation_id UUID NOT NULL UNIQUE, correlation_id VARCHAR(100) NOT NULL, started_at TIMESTAMP WITH TIME ZONE NOT NULL, completed_at TIMESTAMP WITH TIME ZONE);
