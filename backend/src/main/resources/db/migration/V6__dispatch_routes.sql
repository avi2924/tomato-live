-- Historical decision on the second reservation. Route visibility requires both acceptances.
ALTER TABLE rider_offers
    ADD COLUMN paired_order_id uuid REFERENCES orders(id) ON DELETE SET NULL,
    ADD COLUMN own_drop_first boolean,
    ADD COLUMN surge boolean NOT NULL DEFAULT false;
CREATE INDEX paired_orders ON rider_offers(paired_order_id) WHERE paired_order_id IS NOT NULL;
