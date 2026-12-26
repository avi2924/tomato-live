-- Keep completed and expired history out of dispatch and offer-poll scans.
CREATE INDEX live_rider_work ON rider_offers(rider_id,status,expires_at)
    INCLUDE (order_id,offer_id) WHERE status IN ('PENDING','ACCEPTED');
