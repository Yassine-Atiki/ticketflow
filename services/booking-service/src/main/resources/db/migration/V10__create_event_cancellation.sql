CREATE TABLE booking_event_cancellation (
    cancellation_id UUID PRIMARY KEY,
    event_id UUID NOT NULL UNIQUE,
    correlation_id VARCHAR(100) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    completed_at TIMESTAMP WITH TIME ZONE,

    CONSTRAINT booking_event_cancellation_state_check
        CHECK (
            CASE status
                WHEN 'PENDING' THEN completed_at IS NULL
                WHEN 'COMPLETED' THEN completed_at IS NOT NULL
                ELSE FALSE
            END
        )
);

CREATE TABLE booking_event_cancellation_recipient (
    cancellation_id UUID NOT NULL,
    booking_id UUID NOT NULL,
    customer_id UUID NOT NULL,

    PRIMARY KEY (cancellation_id, booking_id),

    FOREIGN KEY (cancellation_id)
        REFERENCES booking_event_cancellation(cancellation_id)
);