CREATE TABLE IF NOT EXISTS public.ticket_verification_limit (
    admin_subject varchar(255) PRIMARY KEY,
    window_started timestamptz NOT NULL,
    attempts bigint NOT NULL CHECK (attempts > 0)
);
