CREATE TABLE booking (
                         id UUID PRIMARY KEY,
                         customer_id UUID NOT NULL,
                         event_id UUID NOT NULL,
                         status VARCHAR(30) NOT NULL,
                         total_amount NUMERIC(12, 2) NOT NULL,
                         currency CHAR(3) NOT NULL,
                         expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
                         idempotency_key VARCHAR(100) NOT NULL,
                         payment_reference VARCHAR(100),
                         cancel_reason VARCHAR(255),
                         version BIGINT NOT NULL DEFAULT 0,
                         created_at TIMESTAMP WITH TIME ZONE NOT NULL,
                         updated_at TIMESTAMP WITH TIME ZONE NOT NULL,

                         CONSTRAINT uq_booking_customer_idempotency
                             UNIQUE (customer_id, idempotency_key)
);

CREATE TABLE booking_line (
                              id UUID PRIMARY KEY,
                              booking_id UUID NOT NULL REFERENCES booking (id),
                              ticket_tier_id UUID NOT NULL,
                              quantity INTEGER NOT NULL CHECK (quantity >= 1),
                              unit_price_snapshot NUMERIC(12, 2) NOT NULL
);

CREATE INDEX idx_booking_line_booking_id ON booking_line (booking_id);