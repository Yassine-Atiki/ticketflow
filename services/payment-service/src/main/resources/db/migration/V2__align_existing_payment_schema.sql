CREATE TABLE IF NOT EXISTS payment_processed_event (
    event_id UUID PRIMARY KEY,
    event_type VARCHAR(50) NOT NULL,
    processed_at TIMESTAMP WITH TIME ZONE NOT NULL
);

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM information_schema.columns
        WHERE table_schema = 'public'
          AND table_name = 'payment_outbox'
          AND column_name = 'payload'
          AND data_type = 'oid'
    ) THEN
        ALTER TABLE payment_outbox
            ALTER COLUMN payload TYPE TEXT
            USING convert_from(lo_get(payload), 'UTF8');
    END IF;
END $$;
