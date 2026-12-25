package com.tomato.live;

import com.fasterxml.jackson.databind.*;
import com.tomato.live.rider.RiderLocations;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Transactional
@SpringBootTest(properties={"JWT_SECRET=integration-only-0123456789abcdef0123456789","ENABLE_EVAL=true"})
@AutoConfigureMockMvc
class RiderTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired StringRedisTemplate redis;
    RiderLocations store;
    String prefix = "test:{"+UUID.randomUUID()+"}";
    UUID a = UUID.randomUUID(), b = UUID.randomUUID();

    @BeforeEach void setup() { store = new RiderLocations(redis,prefix); }
    @AfterEach void clear() { redis.delete(List.of(prefix+":geo",prefix+":seen",prefix+":positions")); }

    @Test void ownership() throws Exception {
        var actors = json.readTree(mvc.perform(post("/api/eval/actors").contentType("application/json")
            .content(AuthTest.SEED.replace("100","2"))).andReturn().getResponse().getContentAsString());
        var id = actors.at("/riders/0/id").asText();
        String path = "/api/riders/"+id+"/location";
        String bearer = "Bearer "+actors.at("/riders/0/token").asText();
        String body = "{\"lat\":12.97,\"lng\":77.59}";
        mvc.perform(post(path).contentType("application/json").content(body)).andExpect(status().isUnauthorized());
        for (String group : List.of("/riders/1","/restaurants/0","/customers/0"))
            mvc.perform(post(path).header("Authorization","Bearer "+actors.at(group+"/token").asText())
                .contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/riders/nearby?lat=12&lng=77").header("Authorization",bearer))
            .andExpect(status().isForbidden());
        for (String bad : List.of("{}","{\"lat\":86,\"lng\":0}","{\"lat\":0,\"lng\":181}"))
            mvc.perform(post(path).header("Authorization",bearer).contentType("application/json").content(bad))
                .andExpect(status().isBadRequest());
        try {
            mvc.perform(post(path).header("Authorization",bearer).contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.online").value(true));
            mvc.perform(get(path).header("Authorization",bearer)).andExpect(jsonPath("$.lat").value(12.97));
        } finally {
            redis.opsForZSet().remove("tomato:{riders}:geo",id);
            redis.opsForZSet().remove("tomato:{riders}:seen",id);
            redis.opsForHash().delete("tomato:{riders}:positions",id);
        }
    }

    @Test void distanceAndMovement() {
        store.ping(b,12.01,77);
        store.ping(a,12.001,77);
        var result = store.nearest(12,77,2000,10);
        assertEquals(List.of(a,b),result.stream().map(RiderLocations.Candidate::id).toList());
        assertEquals(111,result.getFirst().distance_m(),2);
        assertEquals(1,store.nearest(12,77,500,10).size());
        store.ping(a,12.1,77);
        assertEquals(b,store.nearest(12,77,2000,1).getFirst().id());
    }

    @Test void staleBeforeCleanupAndReturn() {
        var time = store.ping(a,12,77).last_seen_ms();
        store.ping(b,12.001,77);
        redis.opsForZSet().add(prefix+":seen",a.toString(),time-60000);
        assertFalse(store.current(a).online());
        assertEquals(b,store.nearest(12,77,500,1).getFirst().id());
        store.cleanOffline();
        assertEquals(1L,redis.opsForZSet().size(prefix+":geo"));
        store.ping(a,12,77);
        store.cleanOffline();
        assertTrue(store.current(a).online());
    }

    @Test void concurrentPings() throws Exception {
        try (var pool = Executors.newFixedThreadPool(12)) {
            var tasks = new ArrayList<Future<?>>();
            for (int i=0;i<100;i++) tasks.add(pool.submit(() -> {
                UUID rider = UUID.randomUUID();
                for (int n=0;n<10;n++) store.ping(rider,12+n*0.0001,77);
                assertEquals(12.0009,store.current(rider).lat(),0.000001);
            }));
            for (var task : tasks) task.get(60,TimeUnit.SECONDS);
        }
        assertEquals(100,store.nearest(12,77,1000,100).size());
    }
}
