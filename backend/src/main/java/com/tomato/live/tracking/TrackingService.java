package com.tomato.live.tracking;

import com.tomato.live.rider.RiderLocations;
import com.tomato.live.tracking.Eta.Point;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class TrackingService {
    private final JdbcClient db;
    private final RiderLocations locations;
    public TrackingService(JdbcClient db, RiderLocations locations) {
        this.db = db;
        this.locations = locations;
    }

    public record Snapshot(UUID order_id, String status, UUID rider_id, Boolean online,
            Double lat, Double lng, Long last_seen_ms, Integer eta_seconds, Integer eta_minutes) {
        public boolean ended() { return status.equals("DELIVERED") || status.equals("CANCELLED"); }
    }

    record Order(UUID id, UUID customer, String status, UUID rider, Point restaurant, Point delivery) {}

    List<Order> orders(Collection<UUID> ids) {
        return db.sql("""
            SELECT o.id,o.customer_id,o.status,o.rider_id,a.lat,a.lng,
                (o.request_body #>> '{delivery,lat}')::float8 AS dest_lat,
                (o.request_body #>> '{delivery,lng}')::float8 AS dest_lng
            FROM orders o JOIN actors a ON o.restaurant_id=a.id WHERE o.id IN (:ids)
            """).param("ids",ids).query((rs,n) -> new Order(
                rs.getObject("id",UUID.class),rs.getObject("customer_id",UUID.class),
                rs.getString("status"),rs.getObject("rider_id",UUID.class),
                rs.getObject("lat")==null || rs.getObject("lng")==null ? null :
                    new Point(rs.getDouble("lat"),rs.getDouble("lng")),
                rs.getObject("dest_lat")==null || rs.getObject("dest_lng")==null ? null :
                    new Point(rs.getDouble("dest_lat"),rs.getDouble("dest_lng")))).list();
    }

    public Snapshot authorized(UUID id, UUID actor, String role) {
        var order = orders(List.of(id)).stream().findFirst()
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND,"Order not found"));
        if (!"ADMIN".equals(role) && !("CUSTOMER".equals(role) && actor.equals(order.customer())))
            throw new ResponseStatusException(FORBIDDEN,"Access denied");
        return snapshot(order);
    }

    Snapshot snapshot(Order order) {
        boolean active = order.status.equals("READY") || order.status.equals("PICKED_UP");
        var loc = active && order.rider != null ? locations.current(order.rider) : null;
        Point rider = loc != null && loc.online() ? new Point(loc.lat(),loc.lng()) : null;
        Integer seconds = Eta.seconds(order.status,rider,order.restaurant,order.delivery);
        return new Snapshot(order.id,order.status,order.rider,loc==null?null:loc.online(),
            rider==null?null:rider.lat(),rider==null?null:rider.lng(),
            loc==null?null:loc.last_seen_ms(),seconds,seconds==null?null:(seconds+59)/60);
    }
}
