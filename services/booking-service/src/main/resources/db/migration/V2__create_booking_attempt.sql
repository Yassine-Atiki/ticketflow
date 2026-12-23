CREATE TABLE booking_attempt (
                                 customer_id UUID NOT NULL,
                                 idempotency_key VARCHAR(100) NOT NULL,
                                 booking_id UUID NOT NULL UNIQUE,
                                 request_fingerprint CHAR(64) NOT NULL,
                                 created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

                                 PRIMARY KEY (customer_id, idempotency_key)
);