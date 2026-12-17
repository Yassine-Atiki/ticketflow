-- One-time migration for an existing tickets table; review before applying.
BEGIN;

ALTER TABLE public.tickets ADD COLUMN IF NOT EXISTS unit_index integer;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM public.tickets
        WHERE booking_line_id IS NULL OR unit_index IS NULL
    ) THEN
        RAISE EXCEPTION 'Existing tickets need booking_line_id and unit_index before migration';
    END IF;

    IF EXISTS (
        SELECT 1 FROM public.tickets
        GROUP BY booking_id, booking_line_id, unit_index HAVING COUNT(*) > 1
    ) THEN
        RAISE EXCEPTION 'Duplicate booking, line and unit values must be resolved before migration';
    END IF;
END $$;

ALTER TABLE public.tickets ALTER COLUMN booking_line_id SET NOT NULL;
ALTER TABLE public.tickets ALTER COLUMN unit_index SET NOT NULL;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conrelid = 'public.tickets'::regclass
          AND conname = 'uk_ticket_booking_line_unit'
    ) THEN
        ALTER TABLE public.tickets ADD CONSTRAINT uk_ticket_booking_line_unit
            UNIQUE (booking_id, booking_line_id, unit_index);
    ELSIF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conrelid = 'public.tickets'::regclass
          AND conname = 'uk_ticket_booking_line_unit'
          AND contype = 'u'
          AND conkey = ARRAY[
              (SELECT attnum FROM pg_attribute WHERE attrelid = 'public.tickets'::regclass AND attname = 'booking_id'),
              (SELECT attnum FROM pg_attribute WHERE attrelid = 'public.tickets'::regclass AND attname = 'booking_line_id'),
              (SELECT attnum FROM pg_attribute WHERE attrelid = 'public.tickets'::regclass AND attname = 'unit_index')
          ]::smallint[]
    ) THEN
        RAISE EXCEPTION 'Existing uk_ticket_booking_line_unit constraint does not match expected columns';
    END IF;
END $$;

COMMIT;
