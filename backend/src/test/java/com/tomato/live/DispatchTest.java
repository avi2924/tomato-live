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
    @Autowired com.tomato.live.dispatch.DispatchController controller;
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

    UUID destination(double delta) {
        UUID id = order();
        db.update("""
            UPDATE orders SET request_body=jsonb_build_object('delivery',
                jsonb_build_object('lat',?::float8,'lng',77)) WHERE id=?
            """,lat+delta,id);
        return id;
    }

    UUID assigned(UUID id) {
        return db.queryForObject("SELECT rider_id FROM rider_offers WHERE order_id=? AND status='PENDING'",
            UUID.class,id);
    }

    org.springframework.security.oauth2.jwt.Jwt token(UUID id) {
        return org.springframework.security.oauth2.jwt.Jwt.withTokenValue("test").header("alg","none")
            .subject(id.toString()).claim("role","RIDER").build();
    }

    @Test void samePickupOrdersHaveOnePrivateOrderedRoute() {
        UUID far=destination(.012), near=destination(.01);
        worker.offer(far);
        worker.offer(near);
        worker.accept(rider,pending(near));
        assertEquals(List.of(),controller.route(rider,token(rider)).get("batches"));
        worker.accept(rider,pending(far));
        assertEquals(List.of(Map.of("restaurant_id",restaurant,"first_order_id",near,"second_order_id",far)),
            controller.route(rider,token(rider)).get("batches"));
        assertEquals(403,assertThrows(ResponseStatusException.class,
            () -> controller.route(rider,token(second))).getStatusCode().value());
        db.update("UPDATE orders SET status='CANCELLED' WHERE id=?",far);
        assertEquals(List.of(),controller.route(rider,token(rider)).get("batches"));
    }

    @Test void incompatibleOrCollectedOrdersCannotBatch() {
        UUID a=destination(.005);
        worker.offer(a);
        worker.accept(rider,pending(a));
        locations.ping(second,lat+.004,77);
        UUID opposite=destination(-.005);
        worker.offer(opposite);
        assertEquals(second,assigned(opposite));
        db.update("UPDATE orders SET status='CANCELLED' WHERE id=?",opposite);
        db.update("UPDATE orders SET status='PICKED_UP' WHERE id=?",a);
        UUID next=destination(.006);
        worker.offer(next);
        assertEquals(second,assigned(next));
    }

    @Test void pressureChangesSelectionButCannotExceedCapacity() {
        locations.ping(rider,lat+.003,77);
        UUID a=destination(.01);
        worker.offer(a);
        worker.accept(rider,pending(a));
        locations.ping(second,lat,77);
        UUID normal=destination(.011);
        worker.offer(normal);
        assertEquals(second,assigned(normal));
        db.update("UPDATE orders SET status='CANCELLED' WHERE id=?",normal);
        UUID busy=destination(.011), waiting=destination(.012);
        worker.offer(busy);
        assertEquals(rider,assigned(busy));
        assertTrue(db.queryForObject("SELECT surge FROM rider_offers WHERE order_id=?",Boolean.class,busy));
        worker.offer(waiting);
        assertEquals(second,assigned(waiting));
        assertEquals(2,used());
    }

    @Test void onlyOneConcurrentCompanionWins() throws Exception {
        UUID a=destination(.01);
        worker.offer(a);
        worker.accept(rider,pending(a));
        List<Runnable> jobs=new ArrayList<>();
        for (int i=0;i<10;i++) {
            UUID b=destination(.011);
            jobs.add(() -> worker.offer(b));
        }
        parallel(jobs);
        assertEquals(2,used());
        assertEquals(1,db.queryForObject("SELECT count(*) FROM rider_offers WHERE paired_order_id=?",Integer.class,a));
    }

    @Test void duplicateMessagesKeepOriginalOfferAndDeadline() {
        UUID id=destination(.005);
        worker.offer(id);
        UUID offer=pending(id);
        worker.offer(id);
        assertEquals(offer,pending(id));
        assertTrue(db.queryForObject("""
            SELECT f.expires_at=d.due_at FROM dispatch_outbox d
            JOIN rider_offers f ON f.order_id=d.order_id WHERE f.offer_id=?
            """,Boolean.class,offer));
        assertEquals(1,used());
    }

    @Test void fullRiderIsSkippedAndCompletedHistoryDoesNotConsumeCapacity() {
        UUID first=destination(.005), next=destination(.006), third=destination(.007);
        worker.offer(first);
        worker.accept(rider,pending(first));
        worker.offer(next);
        locations.ping(second,lat+.008,77);
        worker.offer(third);
        assertEquals(second,assigned(third));
        db.update("UPDATE orders SET status='DELIVERED' WHERE id=?",first);
        UUID replacement=destination(.007);
        worker.offer(replacement);
        assertEquals(rider,assigned(replacement));
        assertEquals(next,db.queryForObject(
            "SELECT paired_order_id FROM rider_offers WHERE order_id=?",UUID.class,replacement));
        assertEquals(2,used());
    }
}
