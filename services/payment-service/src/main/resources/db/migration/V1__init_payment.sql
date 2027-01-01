CREATE TABLE payments (
    id UUID PRIMARY KEY,
    customer_id UUID,
    booking_id UUID NOT NULL,
    active_booking_id UUID UNIQUE,
    payer_name VARCHAR(100) NOT NULL,
    amount NUMERIC(12, 2) NOT NULL,
    refunded_amount NUMERIC(12, 2) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    status VARCHAR(32) NOT NULL,
    provider VARCHAR(40) NOT NULL,
    idempotency_key VARCHAR(255) NOT NULL UNIQUE,
    correlation_id VARCHAR(255) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_payments_booking_id ON payments (booking_id);
CREATE INDEX idx_payments_customer_id ON payments (customer_id);

CREATE TABLE payment_outbox (
    event_id UUID PRIMARY KEY,
    payment_id UUID NOT NULL,
    booking_id UUID NOT NULL,
    event_type VARCHAR(40) NOT NULL,
    payload TEXT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    published_at TIMESTAMP WITH TIME ZONE
);

CREATE TABLE payment_refund_operations (
    id UUID PRIMARY KEY,
    payment_id UUID NOT NULL,
    idempotency_key VARCHAR(255) NOT NULL UNIQUE,
    requested_amount NUMERIC(12, 2),
    applied_amount NUMERIC(12, 2) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE payment_refund_requests (
    request_id UUID PRIMARY KEY,
    booking_id UUID NOT NULL,
    payment_id UUID,
    cancellation_id UUID,
    correlation_id VARCHAR(100) NOT NULL,
    reason VARCHAR(40),
    status VARCHAR(16) NOT NULL,
    failure_code VARCHAR(100),
    result_event_id UUID,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    completed_at TIMESTAMP WITH TIME ZONE
);

CREATE TABLE payment_booking_compensations (
    booking_id UUID PRIMARY KEY,
    cancellation_id UUID,
    correlation_id VARCHAR(100) NOT NULL,
    reason VARCHAR(40),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE payment_processed_event (
    event_id UUID PRIMARY KEY,
    event_type VARCHAR(50) NOT NULL,
    processed_at TIMESTAMP WITH TIME ZONE NOT NULL
);
