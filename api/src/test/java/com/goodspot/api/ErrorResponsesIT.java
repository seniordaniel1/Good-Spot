package com.goodspot.api;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.goodspot.api.weather.NwsUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Session 7: what every failure looks like over HTTP, end to end.
 *
 * The contract being pinned down:
 *   - Every error body is RFC 9457 "problem details" JSON
 *     (Content-Type application/problem+json) with status, title, detail.
 *   - The caller's mistake is 4xx: unknown court 404, bad or missing
 *     parameter 400 (with an "errors" list naming the parameter), wrong HTTP
 *     method 405, unknown URL 404.
 *   - A data source failing is NOT an error: busyness and ranking still
 *     answer 200, with that signal's confidence at 0.
 *
 * Read-only, so no @Transactional. NWS is down unless a test says otherwise.
 */
class ErrorResponsesIT extends IntegrationTest {

    static final String SATURDAY_10AM = "2026-12-12T10:00:00-05:00";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void nwsIsDown() {
        // doThrow().when(...) rather than when(...).thenThrow(...): a test
        // that re-stubs these calls would otherwise trigger the first stub's
        // exception while setting up the second.
        doThrow(new NwsUnavailableException("NWS down (test)")).when(nws).forecastHourlyUrl(any());
        doThrow(new NwsUnavailableException("NWS down (test)")).when(nws).hourlyForecast(any());
    }

    @Test
    void unknownCourtBusynessIs404Problem() throws Exception {
        mvc.perform(get("/courts/{id}/busyness", 999_999).param("at", SATURDAY_10AM))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Court not found"))
                .andExpect(jsonPath("$.detail").value("No court with id 999999"))
                .andExpect(jsonPath("$.courtId").value(999_999))
                .andExpect(jsonPath("$.instance").value("/courts/999999/busyness"));
    }

    @Test
    void unknownCourtWeatherIs404Problem() throws Exception {
        mvc.perform(get("/courts/{id}/weather", 999_999))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Court not found"))
                .andExpect(jsonPath("$.courtId").value(999_999));
    }

    @Test
    void nonNumericCourtIdIs400NotA500() throws Exception {
        mvc.perform(get("/courts/{id}/busyness", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value(containsString("'id'")));
    }

    /**
     * The case session 6 left open. With @Validated on the controller
     * class, a constraint violation came out of an AOP proxy as
     * ConstraintViolationException, which nothing mapped -- a 500 for the
     * caller's mistake.
     */
    @Test
    void latitudeOutOfRangeIs400NamingTheParameter() throws Exception {
        mvc.perform(get("/courts").param("lat", "95").param("lng", "-74.16"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors", hasSize(1)))
                .andExpect(jsonPath("$.errors[0].parameter").value("lat"))
                .andExpect(jsonPath("$.errors[0].message").value(notNullValue()))
                .andExpect(jsonPath("$.errors[0].rejectedValue").value(95.0));
    }

    @Test
    void everyInvalidParameterIsListed() throws Exception {
        mvc.perform(get("/courts").param("lat", "95").param("lng", "-200").param("radiusKm", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors", hasSize(3)))
                .andExpect(jsonPath("$.errors[*].parameter").value(
                        containsInAnyOrder("lat", "lng", "radiusKm")));
    }

    @Test
    void bestCourtsLongitudeOutOfRangeIs400() throws Exception {
        mvc.perform(get("/courts/best").param("lat", "40.8584").param("lng", "-200"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].parameter").value("lng"));
    }

    /** Checked in code rather than by annotation, but the body has the same shape. */
    @Test
    void bestCourtsRadiusAndLimitUseTheSameErrorShape() throws Exception {
        mvc.perform(get("/courts/best").param("lat", "40.8584").param("lng", "-74.1638").param("radiusKm", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors[0].parameter").value("radiusKm"));

        mvc.perform(get("/courts/best").param("lat", "40.8584").param("lng", "-74.1638").param("limit", "51"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].parameter").value("limit"))
                .andExpect(jsonPath("$.errors[0].rejectedValue").value(51));
    }

    @Test
    void missingRequiredParameterIs400() throws Exception {
        mvc.perform(get("/courts").param("lng", "-74.16"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value(containsString("'lat'")));
    }

    @Test
    void nonNumericLatitudeIs400() throws Exception {
        mvc.perform(get("/courts").param("lat", "abc").param("lng", "-74.16"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value(containsString("'lat'")));
    }

    /** Local time without an offset is ambiguous (which zone?), so it is refused. */
    @Test
    void timeWithoutAnOffsetIs400() throws Exception {
        long id = courtId("Veterans Memorial Park");
        mvc.perform(get("/courts/{id}/busyness", id).param("at", "2026-12-12T10:00:00"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value(containsString("'at'")));
    }

    @Test
    void unknownUrlIs404Problem() throws Exception {
        mvc.perform(get("/no-such-endpoint"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void wrongMethodIs405Problem() throws Exception {
        mvc.perform(post("/courts").param("lat", "40.8584").param("lng", "-74.1638"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void weatherEndpointReportsUnavailableNotAnError() throws Exception {
        long id = courtId("Veterans Memorial Park");
        mvc.perform(get("/courts/{id}/weather", id).param("at", SATURDAY_10AM))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNAVAILABLE"));
    }

    /**
     * Not an NWS outage but a bug in the weather path (here: the client
     * throws something other than NwsUnavailableException). Busyness
     * still answers, because BusynessService isolates each signal.
     */
    @Test
    void busynessSurvivesABugInTheWeatherPath() throws Exception {
        doThrow(new IllegalStateException("bug in weather path (test)")).when(nws).forecastHourlyUrl(any());
        long id = courtId("Veterans Memorial Park");

        mvc.perform(get("/courts/{id}/busyness", id).param("at", SATURDAY_10AM))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.signals[3].name").value("weather"))
                .andExpect(jsonPath("$.signals[3].confidence").value(0.0))
                .andExpect(jsonPath("$.confidence").value(lessThanOrEqualTo(0.769)));
    }

    /**
     * The raw weather endpoint has no other signals to fall back on, so
     * the same bug there is an honest 500 -- with a generic message, not
     * the exception text.
     */
    @Test
    void weatherEndpointBugIs500WithoutLeakingDetails() throws Exception {
        doThrow(new IllegalStateException("bug in weather path (test)")).when(nws).forecastHourlyUrl(any());
        long id = courtId("Veterans Memorial Park");

        mvc.perform(get("/courts/{id}/weather", id).param("at", SATURDAY_10AM))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value(not(containsString("bug in weather path"))));
    }

    private long courtId(String name) {
        return jdbc.sql("SELECT id FROM court WHERE name = :name")
                .param("name", name)
                .query(Long.class)
                .single();
    }
}
