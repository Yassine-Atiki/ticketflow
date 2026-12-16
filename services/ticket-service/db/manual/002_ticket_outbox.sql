-- Appliquer dans ticket_db avant d'activer cette version du service.
CREATE TABLE IF NOT EXISTS ticket_outbox (
    event_id uuid PRIMARY KEY,
    event_key varchar(255) NOT NULL,
    payload text NOT NULL,
    created_at timestamptz NOT NULL,
    sent_at timestamptz
);
