CREATE TABLE dispatch_outbox (
    order_id uuid PRIMARY KEY REFERENCES orders ON DELETE CASCADE,
    due_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX dispatch_due ON dispatch_outbox(due_at);

CREATE TABLE rider_offers (
    offer_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id uuid NOT NULL REFERENCES orders ON DELETE CASCADE,
    rider_id uuid NOT NULL REFERENCES actors,
    status text NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING','ACCEPTED','EXPIRED','CANCELLED','COMPLETED')),
    expires_at timestamptz NOT NULL DEFAULT clock_timestamp() + interval '30 seconds',
    accepted_at timestamptz
);
CREATE UNIQUE INDEX one_live_offer ON rider_offers(order_id)
    WHERE status IN ('PENDING','ACCEPTED');
CREATE UNIQUE INDEX one_assignment ON rider_offers(order_id) WHERE accepted_at IS NOT NULL;
CREATE INDEX rider_work ON rider_offers(rider_id,status,expires_at);
CREATE INDEX previous_offers ON rider_offers(order_id,rider_id,expires_at);

-- These changes commit or roll back with the order transition.
CREATE FUNCTION sync_dispatch() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.status='READY' AND NEW.rider_id IS NULL THEN
        INSERT INTO dispatch_outbox(order_id) VALUES (NEW.id) ON CONFLICT DO NOTHING;
    ELSE
        DELETE FROM dispatch_outbox WHERE order_id=NEW.id;
    END IF;
    IF NEW.status IN ('CANCELLED','DELIVERED') THEN
        UPDATE rider_offers SET status=CASE WHEN NEW.status='DELIVERED' THEN 'COMPLETED' ELSE 'CANCELLED' END
        WHERE order_id=NEW.id AND status IN ('PENDING','ACCEPTED');
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER order_dispatch AFTER INSERT OR UPDATE OF status,rider_id ON orders
FOR EACH ROW EXECUTE FUNCTION sync_dispatch();

INSERT INTO dispatch_outbox(order_id) SELECT id FROM orders WHERE status='READY' AND rider_id IS NULL;
