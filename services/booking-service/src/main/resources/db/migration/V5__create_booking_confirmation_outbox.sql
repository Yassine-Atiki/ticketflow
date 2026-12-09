CREATE TABLE booking_confirmation_outbox (
                                             event_id UUID PRIMARY KEY,
                                             booking_id UUID NOT NULL UNIQUE REFERENCES booking(id),
                                             payload JSONB NOT NULL,
                                             created_at TIMESTAMP WITH TIME ZONE NOT NULL,
                                             published_at TIMESTAMP WITH TIME ZONE
);