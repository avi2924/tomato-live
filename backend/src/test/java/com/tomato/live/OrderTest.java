package com.tomato.live;

import com.fasterxml.jackson.databind.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest(properties={"JWT_SECRET=integration-only-0123456789abcdef0123456789","ENABLE_EVAL=true"})
@AutoConfigureMockMvc
class OrderTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    JsonNode customer, other, restaurant, rider;
    String body;

    @BeforeEach void seed() throws Exception {
        var response = mvc.perform(post("/api/eval/actors").contentType("application/json")
            .content(AuthTest.SEED.replace("100","1").replace("customers\":1","customers\":2")))
            .andReturn().getResponse();
        var actors = json.readTree(response.getContentAsString());
        customer = actors.at("/customers/0");
        other = actors.at("/customers/1");
        restaurant = actors.at("/restaurants/0");
        rider = actors.at("/riders/0");
        body = """
            {"restaurant_id":"%s","items":[{"name":"Rice","price":12.50,"quantity":2}]}
            """.formatted(restaurant.get("id").asText());
    }

    @AfterEach void cleanup() {
        if (customer == null || !customer.has("id")) return;
        db.update("DELETE FROM orders WHERE customer_id IN (?,?)", id(customer),id(other));
        for (var actor : List.of(customer,other,restaurant,rider))
            db.update("DELETE FROM actors WHERE id=?",id(actor));
    }

    UUID id(JsonNode actor) { return UUID.fromString(actor.get("id").asText()); }

    JsonNode call(JsonNode actor,String path,String content,String key,Integer... expected) throws Exception {
        var req = content == null ? get("/api/orders"+path) : post("/api/orders"+path)
            .contentType("application/json").content(content);
        if (key != null) req.header("Idempotency-Key",key);
        var res = mvc.perform(req.header("Authorization","Bearer "+actor.get("token").asText()))
            .andReturn().getResponse();
        assertTrue(List.of(expected).contains(res.getStatus()),res.getStatus()+" "+res.getContentAsString());
        return json.readTree(res.getContentAsString());
    }

    @Test void concurrentRetries() throws Exception {
        var start = new CountDownLatch(1);
        var ids = new HashSet<UUID>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var requests = new ArrayList<Future<JsonNode>>();
            for (int i=0;i<20;i++) requests.add(pool.submit(() -> {
                start.await();
                return call(customer,"",body,"race",200,201);
            }));
            start.countDown();
            for (var result : requests) ids.add(id(result.get(30,TimeUnit.SECONDS)));
        }
        assertEquals(1,ids.size());
        assertEquals(1,db.queryForObject("SELECT count(*) FROM order_history WHERE order_id=?",Integer.class,ids.iterator().next()));
        call(customer,"",body.replace("Rice","Soup"),"race",409);
        call(other,"",body,"race",201);
    }

    @Test void restrictions() throws Exception {
        call(customer,"",body,null,400);
        call(rider,"",body,"a",403);
        var order = call(customer,"",body,"a",201);
        assertEquals(25,order.get("total").asInt());
        String path = "/"+id(order);
        call(other,path,null,null,403);
        call(rider,path,null,null,403);
        call(restaurant,path,null,null,200);
        transition(restaurant,path,"ACCEPTED",409);
        transition(restaurant,path,"READY",409);
        transition(customer,path,"ACCEPTED",403);
        transition(customer,path,"CANCELLED",200);
        transition(customer,path,"CANCELLED",409);
    }

    void transition(JsonNode actor,String path,String status,int code) throws Exception {
        var result = call(actor,path+"/status","{\"status\":\""+status+"\"}",null,code);
        if (code == 200) assertEquals(status,result.get("status").asText());
    }

    @Test void lifecycleWithPaymentAndAssignmentFixtures() throws Exception {
        UUID order = id(call(customer,"",body,"a",201));
        String path = "/"+order;
        db.update("UPDATE orders SET payment_status='PAID' WHERE id=?",order);
        transition(restaurant,path,"ACCEPTED",200);
        transition(restaurant,path,"READY",200);
        transition(rider,path,"PICKED_UP",403);
        db.update("UPDATE orders SET rider_id=? WHERE id=?",id(rider),order);
        transition(rider,path,"PICKED_UP",200);
        transition(rider,path,"DELIVERED",200);
        transition(rider,path,"DELIVERED",409);
    }
}
