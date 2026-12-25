package com.tomato.live;

import com.tomato.live.dispatch.DispatchService;
import com.tomato.live.rider.RiderLocations;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"JWT_SECRET=integration-only-0123456789abcdef0123456789",
        "dispatch.enabled=false","tomato.location-prefix=dispatchtest:{${random.uuid}}"})
class DispatchTest {
    @Autowired DispatchService worker;
    @Autowired JdbcTemplate db;
    @Autowired RiderLocations locations;
    UUID rider,second,customer,restaurant;
    double lat = 10 + Math.random()*30;

    UUID actor(String role) {
        return db.queryForObject("INSERT INTO actors(role,lat,lng,capacity) VALUES (?,?,77,2) RETURNING id",
            UUID.class,role,lat);
    }

    @BeforeEach void setup() {
        customer=actor("CUSTOMER");
        restaurant=actor("RESTAURANT");
        rider=actor("RIDER");
        second=actor("RIDER");
        locations.ping(rider,lat,77);
    }

    @AfterEach void cleanup() {
        db.update("DELETE FROM orders WHERE customer_id=?",customer);
        db.update("DELETE FROM actors WHERE id IN (?,?,?,?)",customer,restaurant,rider,second);
    }

    UUID order() {
        return db.queryForObject("""
            INSERT INTO orders(customer_id,restaurant_id,idempotency_key,request_body,total,status,payment_status)
            VALUES (?,?,?,'{}',50,'READY','PAID') RETURNING id
            """,UUID.class,customer,restaurant,UUID.randomUUID().toString());
    }

    UUID pending(UUID id) {
        return db.queryForObject("SELECT offer_id FROM rider_offers WHERE order_id=? AND status='PENDING'",UUID.class,id);
    }

    int used() {
        return db.queryForObject("SELECT count(*) FROM rider_offers WHERE rider_id=? AND status IN ('PENDING','ACCEPTED')",Integer.class,rider);
    }

    void parallel(List<Runnable> jobs) throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var tasks = jobs.stream().map(job -> pool.submit(() -> {start.await(); job.run(); return true;})).toList();
            start.countDown();
            for (var task : tasks) task.get(45,TimeUnit.SECONDS);
        }
    }

    @Test void duplicateDeliveryAndAccept() throws Exception {
        var id = order();
        parallel(Collections.nCopies(12,() -> worker.offer(id)));
        var offer = pending(id);
        var wins = new java.util.concurrent.atomic.AtomicInteger();
        parallel(Collections.nCopies(12,() -> {
            try { worker.accept(rider,offer); wins.incrementAndGet(); }
            catch (ResponseStatusException ex) { assertEquals(409,ex.getStatusCode().value()); }
        }));
        assertEquals(1,wins.get());
        assertEquals(1,used());
        assertEquals(rider,db.queryForObject("SELECT rider_id FROM orders WHERE id=?",UUID.class,id));
        db.update("UPDATE orders SET status='DELIVERED' WHERE id=?",id);
        assertEquals(0,used());
    }

    @Test void capacityRace() throws Exception {
        var jobs = new ArrayList<Runnable>();
        for (int i=0;i<20;i++) {
            UUID id=order();
            jobs.add(() -> worker.offer(id));
        }
        parallel(jobs);
        jobs.forEach(Runnable::run);
        assertEquals(2,used());
        db.update("UPDATE orders SET status='CANCELLED' WHERE customer_id=?",customer);
        assertEquals(0,used());
        assertEquals(0,db.queryForObject("SELECT count(*) FROM dispatch_outbox d JOIN orders o ON o.id=d.order_id WHERE customer_id=?",Integer.class,customer));
    }

    @Test void lateAcceptanceAndReassignment() {
        locations.ping(second,lat+0.01,77);
        var id=order();
        worker.offer(id);
        var first=pending(id);
        assertEquals(404,assertThrows(ResponseStatusException.class,() -> worker.accept(second,first)).getStatusCode().value());
        db.update("UPDATE rider_offers SET expires_at=now()-interval '1 second' WHERE offer_id=?",first);
        assertEquals(409,assertThrows(ResponseStatusException.class,() -> worker.accept(rider,first)).getStatusCode().value());
        worker.offer(id);
        worker.accept(second,pending(id));
        assertEquals(second,db.queryForObject("SELECT rider_id FROM orders WHERE id=?",UUID.class,id));
    }
}
