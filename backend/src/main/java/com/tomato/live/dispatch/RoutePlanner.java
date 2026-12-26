package com.tomato.live.dispatch;

import com.tomato.live.tracking.Eta;
import com.tomato.live.tracking.Eta.Point;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class RoutePlanner {
    private final JdbcTemplate db;

    RoutePlanner(JdbcTemplate db) { this.db = db; }

    record Stop(UUID id, UUID shop, Point destination, String status) {}
    record Choice(UUID rider, UUID partner, Boolean ownFirst, double distance, java.sql.Timestamp retry) {
        double score(boolean surge) {
            return distance - (partner == null ? 0 : surge ? 500 : 100);
        }
    }
    record Ranking(List<Choice> choices, boolean surge) {}

    static Stop stop(Map<String,Object> row) {
        var lat = (Double)row.get("dest_lat");
        var lng = (Double)row.get("dest_lng");
        return new Stop((UUID)row.get("order_id"), (UUID)row.get("restaurant_id"),
            lat == null || lng == null ? null : new Point(lat,lng), (String)row.get("status"));
    }

    private Choice compatible(Stop incoming, Point pickup, Map<String,Object> row, double distance) {
        UUID rider = (UUID)row.get("id");
        var retry = (java.sql.Timestamp)row.get("last_try");
        Choice solo = new Choice(rider,null,null,distance,retry);
        if (row.get("order_id") == null) return solo;
        Stop other = stop(row);
        // Keep the existing capacity-only behavior for orders without destination data.
        if (incoming.destination == null && other.destination == null) return solo;
        if (incoming.destination == null || other.destination == null ||
            !incoming.shop.equals(other.shop) || !"READY".equals(other.status)) return null;
        double a = Eta.km(pickup,incoming.destination);
        double b = Eta.km(pickup,other.destination);
        double gap = Eta.km(incoming.destination,other.destination);
        // Visit the closer stop first. Bound both extra travel and relative detour.
        double detour = Math.min(a,b) + gap - Math.max(a,b);
        if (gap > 1.5 || detour > Math.min(0.6,0.25*Math.max(a,b))) return null;
        return new Choice(rider,other.id,a < b,distance,retry);
    }

    Ranking rank(Stop incoming, Point pickup, Map<UUID,Double> distances) {
        String ids = String.join(",", distances.keySet().stream().map(UUID::toString).toList());
        var rows = db.queryForList("""
            SELECT a.id,h.last_try,o.id AS order_id,o.restaurant_id,o.status,
                (o.request_body #>> '{delivery,lat}')::float8 AS dest_lat,
                (o.request_body #>> '{delivery,lng}')::float8 AS dest_lng
            FROM unnest(string_to_array(?,',')::uuid[]) r(id)
            JOIN actors a ON a.id=r.id
            LEFT JOIN LATERAL (SELECT max(expires_at) AS last_try FROM rider_offers
                WHERE order_id=? AND rider_id=a.id AND status='EXPIRED') h ON true
            LEFT JOIN LATERAL (
                SELECT order_id,count(*) OVER () AS used FROM rider_offers
                WHERE rider_id=a.id AND (status='ACCEPTED' OR (status='PENDING' AND expires_at>now()))
                LIMIT 1
            ) f ON true
            LEFT JOIN orders o ON o.id=f.order_id
            WHERE a.role='RIDER' AND (h.last_try IS NULL OR h.last_try<=now()-interval '2 seconds')
                AND coalesce(f.used,0)<least(a.capacity,2)
            """,ids,incoming.id);
        var choices = new ArrayList<Choice>();
        int idle = 0;
        for (var row : rows) {
            double distance = distances.get(row.get("id"));
            if (row.get("order_id")==null && distance<=1000) idle++;
            var choice = compatible(incoming,pickup,row,distance);
            if (choice!=null) choices.add(choice);
        }
        long demand = db.queryForObject("""
            SELECT count(*) FROM orders o WHERE restaurant_id=? AND status='READY'
              AND payment_status='PAID' AND rider_id IS NULL AND NOT EXISTS (
                SELECT 1 FROM rider_offers f WHERE f.order_id=o.id
                  AND f.status='PENDING' AND f.expires_at>now())
            """,Long.class,incoming.shop);
        boolean surge = demand > idle;
        choices.sort(Comparator.comparing(Choice::retry,Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparingDouble(c -> c.score(surge)).thenComparingDouble(Choice::distance)
            .thenComparing(Choice::rider));
        return new Ranking(choices,surge);
    }
}
