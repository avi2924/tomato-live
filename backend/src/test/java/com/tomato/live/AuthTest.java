package com.tomato.live;

import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Transactional
@SpringBootTest(properties={"JWT_SECRET=integration-only-0123456789abcdef0123456789","ENABLE_EVAL=true"})
@AutoConfigureMockMvc
class AuthTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;

    static final String SEED = """
        {"riders":100,"restaurants":1,"customers":1,"near":{"lat":12,"lng":77},"rider_capacity":2}
        """;

    JsonNode send(String path, String body, int code) throws Exception {
        var result = mvc.perform(post("/api/" + path).contentType("application/json").content(body))
            .andExpect(status().is(code)).andReturn();
        var response = json.readTree(result.getResponse().getContentAsString());
        if (code >= 400) assertEquals(code, response.at("/error/code").asInt());
        return response;
    }

    @Test void roles() throws Exception {
        var actors = send("eval/actors", SEED, 200);
        assertEquals(100, actors.get("riders").size());
        assertEquals(2, actors.at("/riders/0/capacity").asInt());
        for (String role : new String[]{"rider","restaurant","customer"}) {
            var actor = actors.at("/" + role + "s/0");
            assertEquals(role.equals("rider") ? 3 : 2, actor.size());
            String token = "Bearer " + actor.get("token").asText();
            mvc.perform(get("/api/auth/me").header("Authorization",token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(actor.get("id").asText()))
                .andExpect(jsonPath("$.role").value(role.toUpperCase(java.util.Locale.ROOT)));
            mvc.perform(get("/api/admin/counts").header("Authorization",token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value(403));
        }
    }

    @Test void validation() throws Exception {
        send("eval/actors", SEED.replace("77","181"), 400);
        send("auth/register","{}",400);
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").header("Authorization","Bearer fake"))
            .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value(401));
    }

    @Test void credentials() throws Exception {
        String body = """
            {"email":"test-4@example.org","password":"example123"}
            """;
        assertEquals("CUSTOMER",send("auth/register",body,201).get("role").asText());
        send("auth/register",body,409);
        send("auth/login",body.replace("123","456"),401);
        db.update("UPDATE actors SET role='ADMIN' WHERE email='test-4@example.org'");
        String token = send("auth/login",body,200).get("token").asText();
        mvc.perform(get("/api/admin/counts").header("Authorization","Bearer " + token))
            .andExpect(status().isOk());
    }
}
