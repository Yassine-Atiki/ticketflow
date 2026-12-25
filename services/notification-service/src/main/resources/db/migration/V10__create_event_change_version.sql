CREATE TABLE event_change_version (
    event_id UUID PRIMARY KEY,
    last_processed_version BIGINT NOT NULL,
    last_message_id UUID NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,

    CONSTRAINT event_change_version_positive
        CHECK (last_processed_version >= 0)
);