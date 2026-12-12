package com.goodspot.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The app starts against a real Postgres, and its health check says so.
 *
 * Replaces session 1's ApiApplicationTests, which needed `docker compose up`
 * first. Now the test brings its own database.
 */
class ApiApplicationIT extends IntegrationTest {

    @Autowired
    MockMvc mvc;

    @Test
    void contextLoadsAndHealthReportsDatabaseUp() throws Exception {
        // The same check the AWS health check will use in session 15: UP only
        // if the app can actually reach its database.
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.db.status").value("UP"));
    }
}
