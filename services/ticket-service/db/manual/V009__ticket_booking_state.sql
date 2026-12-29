CREATE TABLE IF NOT EXISTS public.ticket_booking_state (
    booking_id uuid PRIMARY KEY,
    cancellation_event_id uuid,
    cancelled_at timestamptz,
    CHECK ((cancellation_event_id IS NULL) = (cancelled_at IS NULL))
);
