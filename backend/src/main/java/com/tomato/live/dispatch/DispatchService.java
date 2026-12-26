package com.tomato.live.dispatch;

import com.tomato.live.rider.RiderLocations;
import java.util.*;
import com.tomato.live.tracking.Eta.Point;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class DispatchService {
    private final JdbcTemplate db;
    private final RiderLocations locations;

    private final RoutePlanner planner;

    DispatchService(JdbcTemplate db, RiderLocations locations, RoutePlanner planner) {
        this.planner = planner;
        this.db = db;
        this.locations = locations;
    }

    @Transactional
    public void offer(UUID order) {
        var rows = db.queryForList("""
            SELECT a.lat,a.lng,o.id AS order_id,o.restaurant_id,o.status,
                (o.request_body #>> '{delivery,lat}')::float8 AS dest_lat,
                (o.request_body #>> '{delivery,lng}')::float8 AS dest_lng
            FROM orders o JOIN actors a ON a.id=o.restaurant_id
            WHERE o.id=? AND o.status='READY' AND o.payment_status='PAID' AND o.rider_id IS NULL
            FOR UPDATE OF o
            """,order);
        if (rows.isEmpty()) return;
        // Use one statement timestamp for both sides of the expiry boundary.
        boolean pending = db.queryForObject("""
            WITH expired AS (
                UPDATE rider_offers SET status='EXPIRED'
                WHERE order_id=? AND status='PENDING' AND expires_at<=statement_timestamp()
            )
            SELECT EXISTS (SELECT 1 FROM rider_offers WHERE order_id=? AND status='PENDING'
                AND expires_at>statement_timestamp())
            """,Boolean.class,order,order);
        if (pending) return;

        var point = rows.getFirst();
        var candidates = locations.nearest((Double)point.get("lat"),(Double)point.get("lng"),5000,Integer.MAX_VALUE);
        if (!candidates.isEmpty()) {
            var distances = new HashMap<UUID,Double>();
            candidates.forEach(c -> distances.put(c.id(),c.distance_m()));
            var incoming = RoutePlanner.stop(point);
            var ranking = planner.rank(incoming,new Point((Double)point.get("lat"),(Double)point.get("lng")),distances);
            for (var choice : ranking.choices()) {
                UUID rider = choice.rider();
                // Every reservation takes the rider lock. Recount in a fresh statement after locking.
                var capacity = db.queryForList("SELECT capacity FROM actors WHERE id=? FOR UPDATE SKIP LOCKED",
                    Integer.class,rider);
                if (capacity.isEmpty()) continue;
                var active = db.queryForList("""
                    SELECT order_id FROM rider_offers WHERE rider_id=?
                    AND (status='ACCEPTED' OR (status='PENDING' AND expires_at>clock_timestamp()))
                    """,UUID.class,rider);
                if (active.size() >= Math.min(2,capacity.getFirst())) continue;
                if (choice.partner()!=null) {
                    if (!active.equals(List.of(choice.partner()))) continue;
                    // Do not wait on an order being picked up, cancelled or accepted.
                    if (db.queryForList("""
                        SELECT id FROM orders WHERE id=? AND status='READY' FOR UPDATE SKIP LOCKED
                        """,UUID.class,choice.partner()).isEmpty()) continue;
                } else if (!active.isEmpty() && (incoming.destination()!=null ||
                        !db.queryForList("SELECT id FROM orders WHERE id=? AND request_body #>> '{delivery,lat}' IS NOT NULL",
                            UUID.class,active.getFirst()).isEmpty())) continue;
                if (!locations.current(rider).online()) continue;
                db.update("""
                    WITH reservation AS (
                        INSERT INTO rider_offers(order_id,rider_id,paired_order_id,own_drop_first,surge)
                        VALUES (?,?,?,?,?) RETURNING order_id,expires_at
                    )
                    UPDATE dispatch_outbox d SET due_at=r.expires_at
                    FROM reservation r WHERE d.order_id=r.order_id
                    """,order,rider,choice.partner(),choice.ownFirst(),ranking.surge());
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
