-- Scope all checks to the idempotency prefix of this run.
WITH batch AS (
    SELECT * FROM orders WHERE idempotency_key LIKE (:'run' || ':%')
), work AS (
    SELECT f.*,a.capacity,
           (SELECT min(changed_at) FROM order_history h
            WHERE h.order_id=f.order_id AND h.status IN ('DELIVERED','CANCELLED')) AS finished
    FROM rider_offers f JOIN batch b ON b.id=f.order_id JOIN actors a ON a.id=f.rider_id
), counts AS (
    SELECT order_id,count(*) AS assignments FROM work WHERE accepted_at IS NOT NULL GROUP BY order_id
), changes AS (
    SELECT rider_id,capacity,accepted_at AS ts,1 AS delta FROM work WHERE accepted_at IS NOT NULL
    UNION ALL
    SELECT rider_id,capacity,finished,-1 FROM work WHERE accepted_at IS NOT NULL AND finished IS NOT NULL
), loads AS (
    SELECT rider_id,capacity,sum(delta) OVER (PARTITION BY rider_id ORDER BY ts,delta) AS active
    FROM changes
)
SELECT json_build_object(
    'orders',(SELECT count(*) FROM batch),
    'verified',(SELECT count(*) FROM batch b JOIN counts c ON b.id=c.order_id AND c.assignments=1
        JOIN work w ON w.order_id=b.id AND w.rider_id=b.rider_id
        WHERE b.status='DELIVERED' AND b.payment_status='PAID' AND w.status='COMPLETED'
          AND w.accepted_at <= w.finished AND w.accepted_at <= w.expires_at),
    'duplicate_orders',(SELECT count(*) FROM counts WHERE assignments>1),
    'over_capacity',(SELECT count(DISTINCT rider_id) FROM loads WHERE active>capacity),
    'peak_active', (SELECT max(active) FROM loads),
    'assigned_riders',(SELECT count(DISTINCT rider_id) FROM loads),
    'accepted_pairs',(SELECT count(*) FROM work w JOIN work companion
        ON companion.order_id=w.paired_order_id AND companion.rider_id=w.rider_id
        WHERE w.accepted_at IS NOT NULL AND companion.accepted_at IS NOT NULL
          AND w.accepted_at<companion.finished AND companion.accepted_at<w.finished),
    'surge_assignments',(SELECT count(*) FROM work WHERE surge AND accepted_at IS NOT NULL),
    'expired',(SELECT count(*) FROM work WHERE status='EXPIRED'),
    'live_offers',(SELECT count(*) FROM work WHERE status IN ('PENDING','ACCEPTED')),
    'outbox',(SELECT count(*) FROM dispatch_outbox d JOIN batch b ON d.order_id=b.id)
);
