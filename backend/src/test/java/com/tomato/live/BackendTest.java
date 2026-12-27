package com.tomato.live;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"ENABLE_EVAL=false", "JWT_SECRET=integration-only-0123456789abcdef0123456789", "management.endpoint.health.show-components=always"})
@AutoConfigureMockMvc
class BackendTest {
    @Autowired MockMvc mvc;
    @Test void evaluationDisabled() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/eval/actors")
            .contentType("application/json").content(AuthTest.SEED)).andExpect(status().isNotFound());
    }

    @Test
    void dependenciesRespond() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk())
                .andExpect(jsonPath("$.components.db.status").value("UP"))
                .andExpect(jsonPath("$.components.redis.status").value("UP"))
                .andExpect(jsonPath("$.components.rabbit.status").value("UP"));
        mvc.perform(get("/api/health")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void publicOriginOpensDocsAndOrdersStayPrivate() throws Exception {
        mvc.perform(get("/")).andExpect(status().isFound()).andExpect(redirectedUrl("/docs"));
        mvc.perform(get("/api/orders/" + java.util.UUID.randomUUID()))
            .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value(401));
    }

    @Test
    void docsExposeHealth() throws Exception {
        mvc.perform(get("/docs")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/health'].get").exists());
    }
}
