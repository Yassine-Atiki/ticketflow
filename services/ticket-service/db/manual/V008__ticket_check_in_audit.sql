CREATE TABLE IF NOT EXISTS public.ticket_check_in_audit (
    ticket_id uuid PRIMARY KEY REFERENCES public.tickets(id),
    admin_subject text NOT NULL,
    action text NOT NULL CHECK (action = 'CHECK_IN'),
    occurred_at timestamptz NOT NULL,
    correlation_id uuid NOT NULL
);
