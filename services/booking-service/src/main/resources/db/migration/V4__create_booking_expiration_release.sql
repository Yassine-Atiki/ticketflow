CREATE TABLE booking_expiration_release (
                                            booking_id UUID PRIMARY KEY REFERENCES booking(id),
                                            event_id UUID NOT NULL,
                                            requested_at TIMESTAMP WITH TIME ZONE NOT NULL,
                                            released_at TIMESTAMP WITH TIME ZONE
);