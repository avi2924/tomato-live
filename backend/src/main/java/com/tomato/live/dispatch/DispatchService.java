package com.tomato.live.dispatch;

import com.tomato.live.rider.RiderLocations;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class DispatchService {
    private final JdbcTemplate db;
    private final RiderLocations locations;

    DispatchService(JdbcTemplate db, RiderLocations locations) {
        this.db = db;
        this.locations = locations;
    }

    @Transactional
    public void offer(UUID order) {
        var rows = db.queryForList("""
            SELECT a.lat,a.lng FROM orders o JOIN actors a ON a.id=o.restaurant_id
            WHERE o.id=? AND o.status='READY' AND o.payment_status='PAID' AND o.rider_id IS NULL
            FOR UPDATE OF o
            """,order);
        if (rows.isEmpty()) return;
        db.update("""
            UPDATE rider_offers SET status='EXPIRED'
            WHERE order_id=? AND status='PENDING' AND expires_at<=clock_timestamp()
            """,order);
        if (!db.queryForList("SELECT 1 FROM rider_offers WHERE order_id=? AND status='PENDING'",order).isEmpty())
            return;

        var point = rows.getFirst();
        var candidates = locations.nearest((Double)point.get("lat"),(Double)point.get("lng"),5000,Integer.MAX_VALUE);
        if (!candidates.isEmpty()) {
            String ids = String.join(",",candidates.stream().map(c -> c.id().toString()).toList());
            // Prefer untried riders, then retry the oldest timed-out rider after a cooldown.
            var available = db.queryForList("""
                SELECT a.id FROM unnest(string_to_array(?,',')::uuid[]) WITH ORDINALITY AS r(id,pos)
                JOIN actors a ON a.id=r.id
                LEFT JOIN LATERAL (SELECT max(expires_at) AS last_try FROM rider_offers
                    WHERE order_id=? AND rider_id=a.id AND status='EXPIRED') h ON true
                WHERE a.role='RIDER' AND (h.last_try IS NULL OR h.last_try <= now()-interval '2 seconds')
                AND a.capacity > (SELECT count(*) FROM rider_offers f WHERE f.rider_id=a.id
                    AND (status='ACCEPTED' OR (status='PENDING' AND expires_at>now())))
                ORDER BY h.last_try ASC NULLS FIRST,r.pos
                """,UUID.class,ids,order);
            for (UUID rider : available) {
                // Every reservation takes the rider lock. Recount in a fresh statement after locking.
                var capacity = db.queryForList("SELECT capacity FROM actors WHERE id=? FOR UPDATE SKIP LOCKED",
                    Integer.class,rider);
                if (capacity.isEmpty()) continue;
                long used = db.queryForObject("""
                    SELECT count(*) FROM rider_offers WHERE rider_id=?
                    AND (status='ACCEPTED' OR (status='PENDING' AND expires_at>clock_timestamp()))
                    """,Long.class,rider);
                if (used >= capacity.getFirst() || !locations.current(rider).online()) continue;
                db.update("INSERT INTO rider_offers(order_id,rider_id) VALUES (?,?)",order,rider);
                db.update("""
                    UPDATE dispatch_outbox SET due_at=(SELECT expires_at FROM rider_offers
                        WHERE order_id=? AND status='PENDING') WHERE order_id=?
                    """,order,order);
                return;
            }
        }
        db.update("UPDATE dispatch_outbox SET due_at=clock_timestamp()+interval '1 second' WHERE order_id=?",order);
    }

    @Transactional
    public Map<String,Object> accept(UUID rider,UUID offer) {
        var orders = db.queryForList("""
            SELECT o.id FROM orders o JOIN rider_offers f ON f.order_id=o.id
            WHERE f.offer_id=? AND f.rider_id=? FOR UPDATE OF o
            """,UUID.class,offer,rider);
        if (orders.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"Offer not found");
        UUID order = orders.getFirst();
        db.queryForObject("SELECT capacity FROM actors WHERE id=? FOR UPDATE",Integer.class,rider);
        if (!locations.current(rider).online()) throw new ResponseStatusException(CONFLICT,"Rider offline");
        int won = db.update("""
            UPDATE rider_offers SET status='ACCEPTED',accepted_at=clock_timestamp()
            WHERE offer_id=? AND status='PENDING' AND expires_at>clock_timestamp()
            """,offer);
        if (won != 1 || db.update("""
            UPDATE orders SET rider_id=? WHERE id=? AND rider_id IS NULL AND status='READY' AND payment_status='PAID'
            """,rider,order) != 1) throw new ResponseStatusException(CONFLICT,"Offer expired or unavailable");
        return Map.of("order_id",order,"rider_id",rider,"offer_id",offer,"status","ACCEPTED");
    }
}
