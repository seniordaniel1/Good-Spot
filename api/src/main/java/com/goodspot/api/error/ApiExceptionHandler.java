package com.goodspot.api.error;

import com.goodspot.api.court.CourtNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * The one place that decides what a failure looks like over HTTP.
 *
 * Every error response is RFC 9457 "problem details" JSON, served as
 * application/problem+json:
 *
 *   { "type": "about:blank", "title": "Court not found", "status": 404,
 *     "detail": "No court with id 7", "instance": "/courts/7/busyness",
 *     "courtId": 7 }
 *
 * The mapping, and why:
 *
 *   caller's mistake ........................ 4xx, with a detail that says what to fix
 *     unknown court ......................... 404 (+ courtId)
 *     bad / missing / unparseable parameter . 400 (+ errors[] naming each parameter)
 *     unknown URL, wrong method ............. 404 / 405 (Spring's own, via the base class)
 *   database unreachable .................... 503: nothing is wrong with the request or
 *                                             our code; retrying later can work
 *   anything else ........................... 500, logged with its stack trace; the body
 *                                             says nothing about the cause
 *
 * What is NOT here: a failing data source such as NWS. Those never reach this
 * class -- WeatherService turns NWS trouble into a STALE/UNAVAILABLE report,
 * and BusynessService turns a failing signal into confidence 0. Degrading is
 * a product decision made where the data is, not an HTTP concern.
 *
 * Extending ResponseEntityExceptionHandler means Spring MVC's own exceptions
 * (missing parameter, type mismatch, 404 for unknown URLs, 405, 415...) get
 * problem-details bodies too. Spring Boot backs off its own equivalent handler
 * when one of these beans exists, so there is exactly one.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    /** One entry in a 400's "errors" list. */
    public record ParameterError(String parameter, String message, Object rejectedValue) {
    }

    @ExceptionHandler(CourtNotFoundException.class)
    ResponseEntity<ProblemDetail> courtNotFound(CourtNotFoundException ex) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
        body.setTitle("Court not found");
        body.setProperty("courtId", ex.courtId());
        return respond(body);
    }

    @ExceptionHandler(InvalidRequestParameterException.class)
    ResponseEntity<ProblemDetail> invalidParameter(InvalidRequestParameterException ex) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "Invalid request parameter: " + ex.parameter());
        body.setProperty("errors", List.of(new ParameterError(ex.parameter(), ex.reason(), ex.rejectedValue())));
        return respond(body);
    }

    /**
     * Constraint annotations on controller parameters (@DecimalMax("90") on
     * lat, and so on) are checked by Spring MVC's built-in method validation,
     * which throws HandlerMethodValidationException. The base class already
     * answers 400, but with the detail "Validation failure" and no hint which
     * parameter failed. This adds that.
     *
     * For this to be reached, controllers must NOT carry a class-level
     * @Validated: that switches to the older AOP-proxy validation, which
     * throws jakarta's ConstraintViolationException instead -- unmapped, so a
     * 500. ErrorResponsesIT fails if that comes back.
     */
    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<ParameterError> errors = new ArrayList<>();
        for (ParameterValidationResult result : ex.getParameterValidationResults()) {
            String name = parameterName(result.getMethodParameter());
            for (MessageSourceResolvable error : result.getResolvableErrors()) {
                errors.add(new ParameterError(name, error.getDefaultMessage(), result.getArgument()));
            }
        }
        ProblemDetail body = ex.getBody();
        body.setDetail("Invalid request parameters: "
                + String.join(", ", errors.stream().map(ParameterError::parameter).distinct().toList()));
        body.setProperty("errors", errors);
        return handleExceptionInternal(ex, body, headers, status, request);
    }

    /**
     * Postgres is down or unreachable (connection refused, pool timed out,
     * connection dropped mid-query). Logged without a stack trace: the
     * message says it all, and during an outage every request would print
     * the same 100 lines.
     */
    @ExceptionHandler({DataAccessResourceFailureException.class, TransientDataAccessResourceException.class})
    ResponseEntity<ProblemDetail> databaseUnavailable(RuntimeException ex, HttpServletRequest request) {
        log.error("Database unavailable on {} {}: {}", request.getMethod(), request.getRequestURI(), ex.getMessage());
        return respond(ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "The court database is temporarily unavailable. Try again shortly."));
    }

    /**
     * The safety net: a bug, or a failure nobody planned for. The full
     * exception goes to the log, where we can see it; the client gets a
     * generic message, because exception text can contain SQL, hostnames or
     * file paths that are nobody else's business.
     */
    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> unexpected(Exception ex, HttpServletRequest request) {
        log.error("Unhandled exception on {} {}", request.getMethod(), request.getRequestURI(), ex);
        return respond(ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
                "Something went wrong on our side. It has been logged."));
    }

    private static ResponseEntity<ProblemDetail> respond(ProblemDetail body) {
        return ResponseEntity.status(body.getStatus()).body(body);
    }

    /** The name the client used: @RequestParam's explicit name if set, else the Java parameter name. */
    private static String parameterName(MethodParameter parameter) {
        RequestParam requestParam = parameter.getParameterAnnotation(RequestParam.class);
        if (requestParam != null) {
            if (!requestParam.name().isEmpty()) {
                return requestParam.name();
            }
            if (!requestParam.value().isEmpty()) {
                return requestParam.value();
            }
        }
        String name = parameter.getParameterName();
        return name != null ? name : "arg" + parameter.getParameterIndex();
    }
}
