CREATE TABLE orders (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    customer_id uuid NOT NULL REFERENCES actors,
    restaurant_id uuid NOT NULL REFERENCES actors,
    rider_id uuid REFERENCES actors,
    idempotency_key varchar(128) NOT NULL,
    request_body jsonb NOT NULL,
    total numeric(14,2) NOT NULL CHECK (total > 0),
    status text NOT NULL DEFAULT 'PLACED' CHECK (status IN
        ('PLACED','ACCEPTED','READY','PICKED_UP','DELIVERED','CANCELLED')),
    payment_status text NOT NULL DEFAULT 'PENDING' CHECK (payment_status IN ('PENDING','PAID','REFUNDED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    ready_at timestamptz,
    UNIQUE(customer_id,idempotency_key)
);
CREATE INDEX orders_restaurant ON orders(restaurant_id,status);
CREATE INDEX orders_rider ON orders(rider_id,status);
CREATE TABLE order_history (
    seq bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id uuid NOT NULL REFERENCES orders ON DELETE CASCADE,
    actor_id uuid NOT NULL REFERENCES actors,
    status text NOT NULL,
    changed_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX history_by_order ON order_history(order_id,seq);
