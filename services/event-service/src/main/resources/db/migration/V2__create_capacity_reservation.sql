CREATE TABLE capacity_reservation (
    booking_id UUID CONSTRAINT capacity_reservation_pkey PRIMARY KEY,
    event_id UUID NOT NULL REFERENCES event(id),
    released BOOLEAN NOT NULL
);

CREATE TABLE capacity_reservation_line (
    booking_id UUID NOT NULL REFERENCES capacity_reservation(booking_id),
    line_index INTEGER NOT NULL,
    ticket_tier_id UUID NOT NULL REFERENCES ticket_tier(id),
    quantity INTEGER NOT NULL CHECK (quantity > 0),
    reserved_capacity INTEGER NOT NULL CHECK (reserved_capacity >= 0),
    released_capacity INTEGER CHECK (released_capacity >= 0),
    PRIMARY KEY (booking_id, line_index),
    UNIQUE (booking_id, ticket_tier_id)
);
