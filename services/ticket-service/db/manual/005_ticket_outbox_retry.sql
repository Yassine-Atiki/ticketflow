BEGIN;
ALTER TABLE public.ticket_outbox
    ADD COLUMN IF NOT EXISTS attempts integer NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS next_attempt_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN IF NOT EXISTS failed_at timestamptz;

CREATE INDEX IF NOT EXISTS ix_ticket_outbox_pending
    ON public.ticket_outbox (next_attempt_at, created_at, event_id)
    WHERE sent_at IS NULL AND failed_at IS NULL;
COMMIT;
