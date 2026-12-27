ALTER TABLE public.tickets
    ADD COLUMN IF NOT EXISTS control_code_encrypted varchar(255);
