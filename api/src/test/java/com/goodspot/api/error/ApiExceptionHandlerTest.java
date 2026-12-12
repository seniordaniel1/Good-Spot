package com.goodspot.api.error;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.goodspot.api.court.CourtNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The exception -> HTTP mapping, on its own: a tiny controller that throws
 * each kind of exception, wired to ApiExceptionHandler with standalone
 * MockMvc. No Spring Boot context, no database, no Docker, so this runs in
 * `./mvnw test`.
 *
 * These cover the cases an integration test can't trigger on demand: the
 * database refusing connections, and a plain bug. The everyday cases (unknown
 * court, bad parameters) are tested end to end in ErrorResponsesIT.
 */
class ApiExceptionHandlerTest {

    /** Stands in for real controllers; each endpoint fails one way. */
    @RestController
    static class FailingController {

        @GetMapping("/court-missing")
        String courtMissing() {
            throw new CourtNotFoundException(42);
        }

        @GetMapping("/bad-limit")
        String badLimit() {
            throw new InvalidRequestParameterException("limit", "must be between 1 and 50", 0);
        }

        @GetMapping("/db-down")
        String dbDown() {
            throw new CannotGetJdbcConnectionException("Connection to db.internal:5432 refused");
        }

        @GetMapping("/bad-sql")
        String badSql() {
            throw new BadSqlGrammarException("findNear", "SELECT secret_column FROM court",
                    new java.sql.SQLException("column does not exist"));
        }

        @GetMapping("/bug")
        String bug() {
            throw new IllegalStateException("internal detail: password=hunter2");
        }
    }

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new FailingController())
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @Test
    void unknownCourtIs404ProblemWithTheId() throws Exception {
        mvc.perform(get("/court-missing"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Court not found"))
                .andExpect(jsonPath("$.detail").value("No court with id 42"))
                .andExpect(jsonPath("$.courtId").value(42));
    }

    @Test
    void invalidParameterIs400WithTheSameErrorsShapeAsAnnotationValidation() throws Exception {
        mvc.perform(get("/bad-limit"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value("Invalid request parameter: limit"))
                .andExpect(jsonPath("$.errors[0].parameter").value("limit"))
                .andExpect(jsonPath("$.errors[0].message").value("must be between 1 and 50"))
                .andExpect(jsonPath("$.errors[0].rejectedValue").value(0));
    }

    @Test
    void databaseUnreachableIs503AndHidesConnectionDetails() throws Exception {
        // 503, not 500: the request was fine and nothing in our code is
        // wrong; a dependency is down. Retrying later is reasonable.
        mvc.perform(get("/db-down"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.detail").value(not(containsString("db.internal"))));
    }

    @Test
    void otherDatabaseErrorsAre500NotDisguisedAsOutages() throws Exception {
        // Bad SQL is our bug. Reporting it as 503 would tell clients and
        // health checks "try again later" when trying again can never work.
        mvc.perform(get("/bad-sql"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.detail").value(not(containsString("secret_column"))));
    }

    @Test
    void unexpectedExceptionIs500WithoutLeakingItsMessage() throws Exception {
        mvc.perform(get("/bug"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.title").value("Internal Server Error"))
                .andExpect(jsonPath("$.detail").value(not(containsString("hunter2"))));
    }
}
