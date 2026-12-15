package com.goodspot.api;

import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.goodspot.api.weather.NwsUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The public endpoints, end to end: HTTP request -> controller -> services ->
 * real SQL on real Postgres -> JSON.
 *
 * MockMvc calls the app in-process without opening a network port, but goes
 * through the whole Spring MVC stack (parameter binding, validation, error
 * status mapping, JSON serialisation). That is the layer unit tests skip.
 *
 * NWS is down in every test here, on purpose: it makes the weather part
 * deterministic, and it exercises the product's core promise from CLAUDE.md --
 * a failing source lowers confidence, the request still succeeds.
 *
 * Read-only (no rows written), so no @Transactional needed.
 */
class CourtsApiIT extends IntegrationTest {

    /** A Saturday morning, on the courts' local clock (EST, UTC-5). */
    static final String SATURDAY_10AM = "2026-12-12T10:00:00-05:00";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void nwsIsDown() {
        when(nws.forecastHourlyUrl(any())).thenThrow(new NwsUnavailableException("NWS down (test)"));
        when(nws.hourlyForecast(any())).thenThrow(new NwsUnavailableException("NWS down (test)"));
    }

    @Test
    void nearbyCourtsAreListedNearestFirst() throws Exception {
        mvc.perform(get("/courts").param("lat", "40.8584").param("lng", "-74.1638").param("radiusKm", "15"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(4)))
                .andExpect(jsonPath("$[*].court.name").value(contains(
                        "Veterans Memorial Park", "Samuel Nelkin County Park", "Demuro Park", "Foley Field")))
                .andExpect(jsonPath("$[0].distanceKm").value(closeTo(2.784092, 0.001)))
                // NULL lighting reaches the client as null, not false.
                .andExpect(jsonPath("$[0].court.lit").value(nullValue()));
    }

    @Test
    void noCourtsInRangeIsAnEmptyArray() throws Exception {
        mvc.perform(get("/courts").param("lat", "0").param("lng", "0").param("radiusKm", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void busynessOfAnUnknownCourtIs404() throws Exception {
        mvc.perform(get("/courts/{id}/busyness", Long.MAX_VALUE).param("at", SATURDAY_10AM))
                .andExpect(status().isNotFound());
    }

    @Test
    void busynessStillAnswersWhenNwsIsDownWithLowerConfidence() throws Exception {
        long id = courtId("Veterans Memorial Park");

        // Weather is 0.30 of 1.30 total signal weight. With weather contributing
        // no evidence, confidence can be at most 1.00 / 1.30 = 0.769.
        mvc.perform(get("/courts/{id}/busyness", id).param("at", SATURDAY_10AM))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.courtId").value(id))
                .andExpect(jsonPath("$.courtName").value("Veterans Memorial Park"))
                .andExpect(jsonPath("$.at").value(SATURDAY_10AM))
                .andExpect(jsonPath("$.signals[*].name").value(contains("dayTime", "daylight", "holiday", "weather")))
                .andExpect(jsonPath("$.signals[3].confidence").value(0.0))
                .andExpect(jsonPath("$.confidence").value(lessThanOrEqualTo(0.769)));
    }

    @Test
    void bestCourtsAreRankedWithinTheRadius() throws Exception {
        mvc.perform(get("/courts/best")
                        .param("lat", "40.8584").param("lng", "-74.1638")
                        .param("at", SATURDAY_10AM).param("radiusKm", "15"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(4)))
                .andExpect(jsonPath("$[*].rank").value(contains(1, 2, 3, 4)))
                .andExpect(jsonPath("$[*].distanceKm").value(everyItem(lessThanOrEqualTo(15.0))))
                .andExpect(jsonPath("$[*].confidence").value(everyItem(lessThanOrEqualTo(0.769))));
    }

    @Test
    void bestCourtsHonoursTheLimit() throws Exception {
        mvc.perform(get("/courts/best")
                        .param("lat", "40.8584").param("lng", "-74.1638")
                        .param("at", SATURDAY_10AM).param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[*].rank").value(contains(1, 2)));
    }

    @Test
    void bestCourtsRejectsANonPositiveRadius() throws Exception {
        mvc.perform(get("/courts/best").param("lat", "40.8584").param("lng", "-74.1638").param("radiusKm", "0"))
                .andExpect(status().isBadRequest());
    }

    private long courtId(String name) {
        return jdbc.sql("SELECT id FROM court WHERE name = :name")
                .param("name", name)
                .query(Long.class)
                .single();
    }
}
