CREATE TABLE payment_events (
    event_id varchar(255) PRIMARY KEY,
    order_id uuid NOT NULL UNIQUE REFERENCES orders(id),
    amount numeric(14,2) NOT NULL CHECK (amount > 0),
    received_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
