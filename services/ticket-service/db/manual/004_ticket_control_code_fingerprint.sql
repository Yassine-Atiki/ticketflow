BEGIN;

ALTER TABLE public.tickets
    ADD COLUMN IF NOT EXISTS control_code_fingerprint varchar(64);

CREATE UNIQUE INDEX IF NOT EXISTS uk_ticket_control_code_fingerprint
    ON public.tickets (control_code_fingerprint);

COMMIT;
