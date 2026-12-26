package com.tomato.live.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"JWT_SECRET=integration-only-0123456789abcdef0123456789",
    "ENABLE_EVAL=true", "tomato.limits.enabled=true", "tomato.limits.general=1",
    "tomato.limits.orders=1", "tomato.limits.support=1",
    "tomato.limits.auth=1", "tomato.limits.location=1", "tomato.limits.seconds=60"})
@AutoConfigureMockMvc
class RateLimitsTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired RateLimits limits;
    @Autowired StringRedisTemplate redis;
    @Autowired Errors errors;

    @Test @Transactional void verifiedSubjectsAndRoutesHaveIndependentBudgets() throws Exception {
        String seed = """
            {"riders":2,"restaurants":1,"customers":1,"near":{"lat":12,"lng":77},"rider_capacity":2}
            """;
        var riders = json.readTree(mvc.perform(post("/api/eval/actors")
            .contentType("application/json").content(seed)).andExpect(status().is2xxSuccessful())
            .andReturn().getResponse().getContentAsString()).get("riders");
        String a = "Bearer " + riders.get(0).get("token").asText();
        String b = "Bearer " + riders.get(1).get("token").asText();
        String me = "/api/auth/me";
        mvc.perform(get(me)).andExpect(status().isUnauthorized());
        mvc.perform(get(me).header("Authorization", a)).andExpect(status().isOk());
        mvc.perform(get(me).header("Authorization", a)).andExpect(status().isTooManyRequests())
            .andExpect(header().string("Retry-After", org.hamcrest.Matchers.matchesPattern("[1-9][0-9]*")))
            .andExpect(jsonPath("$.error.code").value(429))
            .andExpect(jsonPath("$.error.message").value("Too many requests"));
        mvc.perform(get(me).header("Authorization", b)).andExpect(status().isOk());
        for (String path : List.of("/api/orders", "/api/support/ask")) {
            mvc.perform(post(path).header("Authorization", a).contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest());
            mvc.perform(post(path).header("Authorization", a)).andExpect(status().isTooManyRequests());
        }
        String location = "/api/riders/" + riders.get(0).get("id").asText() + "/location";
        mvc.perform(post(location).header("Authorization", a).contentType("application/json").content("{}"))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/api/riders/" + UUID.randomUUID() + "/location").header("Authorization", a))
            .andExpect(status().isTooManyRequests());
    }

    @Test void publicAuthSharesPeerBudgetAndIgnoresForwardedHeaders() throws Exception {
        String peer = "2001:db8::" + Integer.toHexString(ThreadLocalRandom.current().nextInt(65536));
        String key = "tomato:limits:v1:auth:" + peer;
        try {
            mvc.perform(post("/api/auth/login").with(r -> { r.setRemoteAddr(peer); return r; })
                .contentType("application/json").content("{}")).andExpect(status().isBadRequest());
            mvc.perform(post("/api/auth/register").with(r -> { r.setRemoteAddr(peer); return r; })
                .header("X-Forwarded-For", "192.0.2.1")).andExpect(status().isTooManyRequests());
        } finally {
            redis.delete(key);
        }
    }

    @Test void concurrentInstancesShareOneQuota() throws Exception {
        String id = UUID.randomUUID().toString();
        var other = new RateLimits(redis, errors, new RateLimits.Policy(60,1,1,1,1,1));
        try (var pool = Executors.newFixedThreadPool(12)) {
            var start = new CountDownLatch(1);
            var calls = new ArrayList<Future<Long>>();
            for (int i = 0; i < 48; i++) {
                var node = i % 2 == 0 ? limits : other;
                calls.add(pool.submit(() -> {
                    start.await();
                    return node.take("test", id, 7);
                }));
            }
            start.countDown();
            int admitted = 0;
            for (var call : calls) if (call.get(10, TimeUnit.SECONDS) == 0) admitted++;
            assertEquals(7, admitted);
        } finally {
            redis.delete("tomato:limits:v1:test:" + id);
        }
    }

    @Test void windowExpires() throws Exception {
        var shortWindow = new RateLimits(redis, errors, new RateLimits.Policy(1,1,1,1,1,1));
        String id = UUID.randomUUID().toString();
        assertEquals(0, shortWindow.take("test", id, 1));
        long wait = shortWindow.take("test", id, 1);
        assertTrue(wait > 0 && wait <= 1000);
        Thread.sleep(wait + 100);
        assertEquals(0, shortWindow.take("test", id, 1));
    }
}
