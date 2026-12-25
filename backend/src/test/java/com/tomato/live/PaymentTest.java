package com.tomato.live;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties={"JWT_SECRET=integration-only-0123456789abcdef0123456789","WEBHOOK_SECRET=test-key"})
@AutoConfigureMockMvc
class PaymentTest {
    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    UUID customer,restaurant,order,other;
    String event = UUID.randomUUID().toString();
    long now = Instant.now().getEpochSecond();

    @BeforeEach void setup() {
        customer = db.queryForObject("INSERT INTO actors(role) VALUES ('CUSTOMER') RETURNING id",UUID.class);
        restaurant = db.queryForObject("INSERT INTO actors(role) VALUES ('RESTAURANT') RETURNING id",UUID.class);
        order = create();
        other = create();
    }

    UUID create() {
        return db.queryForObject("""
            INSERT INTO orders(customer_id,restaurant_id,total,request_body,idempotency_key)
            VALUES (?,?,125.50,'{}',?) RETURNING id
            """,UUID.class,customer,restaurant,UUID.randomUUID().toString());
    }

    @AfterEach void cleanup() {
        db.update("DELETE FROM payment_events WHERE order_id IN (?,?)",order,other);
        db.update("DELETE FROM orders WHERE customer_id=?",customer);
        db.update("DELETE FROM actors WHERE id IN (?,?)",customer,restaurant);
    }

    String body(UUID id) {
        return """
            { "type":"payment.succeeded", "id":"%s",
              "data":{"order_id":"%s","amount":125.5} }
            """.formatted(event,id);
    }

    String sign(String raw,long t) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("test-key".getBytes(UTF_8),"HmacSHA256"));
        return "t="+t+",v1="+HexFormat.of().formatHex(mac.doFinal((t+"."+raw).getBytes(UTF_8)));
    }

    int send(String raw,String signature) throws Exception {
        return mvc.perform(post("/api/payments/webhook").contentType("application/json")
            .header("X-Signature",signature).content(raw.getBytes(UTF_8))).andReturn().getResponse().getStatus();
    }

    int pay(String raw) throws Exception { return send(raw,sign(raw,now)); }

    @Test void signatures() throws Exception {
        String raw = body(order);
        assertEquals(401,send(raw,""));
        assertEquals(401,send(raw+" ",sign(raw,now)));
        assertEquals(401,send(raw,sign(raw,now-400)));
        assertEquals(401,send(raw,sign(raw,now+400)));
        assertEquals(200,pay(raw));
    }

    @Test void replay() throws Exception {
        assertEquals(200,pay(body(order)));
        assertEquals(409,pay(body(order)));
        assertEquals(409,pay(body(other)));
        assertEquals("PENDING",db.queryForObject("SELECT payment_status FROM orders WHERE id=?",String.class,other));
    }

    @Test void invalidEvents() throws Exception {
        assertEquals(400,pay("{"));
        assertEquals(400,pay(body(order).replace("125.5","125.51")));
        assertEquals(400,pay(body(order).replace("succeeded","failed")));
        assertEquals(404,pay(body(UUID.randomUUID())));
        db.update("UPDATE orders SET status='CANCELLED' WHERE id=?",order);
        assertEquals(409,pay(body(order)));
        assertEquals(0,db.queryForObject("SELECT count(*) FROM payment_events WHERE order_id=?",Integer.class,order));
    }

    @Test void race() throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var results = new ArrayList<Future<Integer>>();
            for (int i=0;i<10;i++) {
                String raw = body(order).replace(event,UUID.randomUUID().toString());
                results.add(pool.submit(() -> { start.await(); return pay(raw); }));
            }
            start.countDown();
            int accepted = 0;
            for (var result : results) {
                if (result.get(30,TimeUnit.SECONDS)==200) accepted++;
                else assertEquals(409,result.get());
            }
            assertEquals(1,accepted);
        }
        assertEquals(1,db.queryForObject("SELECT count(*) FROM payment_events WHERE order_id=?",Integer.class,order));
        assertEquals("PAID",db.queryForObject("SELECT payment_status FROM orders WHERE id=?",String.class,order));
    }
}
