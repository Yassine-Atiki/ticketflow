ALTER TABLE event_audit_log
    ALTER COLUMN resource_id TYPE VARCHAR(64)
    USING resource_id::text;
