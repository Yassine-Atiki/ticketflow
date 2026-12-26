CREATE TABLE IF NOT EXISTS public.tickets (
    id uuid PRIMARY KEY,
    booking_id uuid NOT NULL,
    booking_line_id uuid NOT NULL,
    unit_index integer NOT NULL,
    owner_subject varchar(255) NOT NULL,
    event_id uuid,
    status varchar(255) NOT NULL,
    issued_at timestamptz NOT NULL,
    version bigint,
    CONSTRAINT uk_ticket_booking_line_unit UNIQUE (booking_id, booking_line_id, unit_index)
);
