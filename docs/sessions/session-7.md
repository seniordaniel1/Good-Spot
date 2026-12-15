# Session 7: Error handling

**Status:** built on `agent/v1`, 2026-12-10. 5 unit tests + 15 integration
tests written. **None ran here.** This environment still has no Docker
daemon, and Maven Central is blocked (HTTP 403 from the proxy), so the
project **was not compiled**. `javac` with no classpath found no syntax
errors. The Spring 7 API names were checked against the official docs,
not against a compiler (see Verification). Run `cd api && ./mvnw verify`
with Docker running to get the real result.

## What was built

The task: unknown court → 404, NWS down → lower confidence but still a
score. The NWS half was already true (sessions 3–4, proven in session 6's
`CourtsApiIT`). The 404 half worked, but only as a one-off in each
controller. So this session is about one **consistent error contract** for
the whole API, plus a real bug it uncovered.

| File | What it does |
|---|---|
| `error/ApiExceptionHandler` | The single `@RestControllerAdvice` that turns every exception into an HTTP response. Extends Spring's `ResponseEntityExceptionHandler`, so Spring's own errors (missing parameter, bad type, unknown URL, wrong method) use the same format. |
| `court/CourtNotFoundException` | Domain exception: "no court with this id". Knows nothing about HTTP. |
| `error/InvalidRequestParameterException` | For parameter checks done in code (radius/limit bounds come from config, so they can't be annotations). Produces the same 400 body as annotation failures. |
| `CourtController`, `BusynessController`, `BestCourtsController` | Throw the two exceptions above instead of `ResponseStatusException`. **Class-level `@Validated` removed** (see the bug below). |
| `error/ApiExceptionHandlerTest` (5, unit) | DB unreachable → 503, bad SQL → 500, a bug → 500 without leaking its message, plus the 404/400 shapes. Standalone MockMvc: no Spring Boot context, no Docker. |
| `ErrorResponsesIT` (15, integration) | Every error end to end against real Postgres: 404s, 400s (range, missing, unparseable, no-offset time, non-numeric id), 404/405 routing, NWS down → weather `UNAVAILABLE`, a bug in the weather path → busyness still 200 but the raw weather endpoint 500. |

### The contract

Every error body is **RFC 9457 problem details**, `Content-Type: application/problem+json`:

```json
{ "type": "about:blank", "title": "Court not found", "status": 404,
  "detail": "No court with id 7", "instance": "/courts/7/busyness", "courtId": 7 }
```

```json
{ "title": "Bad Request", "status": 400,
  "detail": "Invalid request parameters: lat",
  "errors": [ { "parameter": "lat", "message": "must be less than or equal to 90", "rejectedValue": 95.0 } ] }
```

| Situation | Status | Why |
|---|---|---|
| Unknown court id | 404 | The thing you named doesn't exist. Body carries `courtId`. |
| Bad / missing / unparseable parameter | 400 | Your request is wrong; `errors[]` says which parameter and why. |
| Unknown URL / wrong method | 404 / 405 | Spring's own, same format. |
| Postgres unreachable | **503** | Nothing wrong with the request or our code. Retrying later can work. |
| Anything else (a bug) | 500 | Full stack trace to the log. The body says nothing about the cause. |
| NWS down | **200** | Not an error at all: lower confidence. Never reaches the handler. |
| No courts in range | 200 `[]` | An empty list is a valid answer (session 2's decision). |

### The bug this fixed

Session 6 noted that `/courts?lat=95` had never been pinned down. Here's
why it matters. `CourtController` and `BestCourtsController` had
`@Validated` on the class. Since Spring 6.1, Spring MVC validates
`@RequestParam` constraints itself and throws
`HandlerMethodValidationException`, which maps to 400. But the Spring docs
say a class-level `@Validated` switches to the **older AOP-proxy
validation** instead. That throws jakarta's `ConstraintViolationException`,
which no Spring MVC resolver maps, so it falls through to a **500**. The
client's typo looked like our crash. Fix: remove `@Validated`. I couldn't
run the old code to watch it return 500. That conclusion comes from the
Spring docs, not from an observed response. The new tests fail if
`@Validated` is ever added back.

## Decisions (interview framing)

**1. RFC 9457 problem details, not a custom error JSON.**
Options: a home-made `{ "error": "...", "code": ... }` / Spring Boot's
default `/error` body (`timestamp, status, error, path`) / RFC 9457 ←
chosen. RFC 9457 is a published standard (it replaced RFC 7807), Spring
builds it in (`ProblemDetail`), and clients and API tools recognise
`application/problem+json`. It allows extra fields (`courtId`, `errors`),
so we lose nothing. Cost: slightly more verbose, and `type` stays
`about:blank` because we don't host per-error documentation pages.

**2. One `@RestControllerAdvice`, domain exceptions that don't know HTTP.**
Options: keep `ResponseStatusException` in each controller / annotate
exceptions with `@ResponseStatus` / throw plain domain exceptions and map
them centrally ← chosen. With `ResponseStatusException`, every controller
repeats "404 + message", and they drift apart (two already had). Central
mapping is where you look to answer "what can this API return?". And
`CourtNotFoundException` stays usable from v2's Kafka consumer, where a
status code is meaningless. Cost: you have to know the advice exists. A
reader of the controller sees `throw new CourtNotFoundException(id)`, not
the 404.

**3. 503 for "database unreachable", 500 for every other database error.**
`DataAccessResourceFailureException` (connection refused, pool timeout,
connection dropped) and `TransientDataAccessResourceException` → 503. Bad
SQL, constraint violations and the like → 500. A 503 tells clients, load
balancers and (in session 15) CloudWatch alarms "outage, retry". A 500
says "bug, retrying won't help". Lumping them together hides which one
you're paged for. Not added: a `Retry-After` header. Any number would be a
guess with nothing measured behind it.

**4. Never put exception text in a 5xx body.**
Exception messages can contain SQL, hostnames and file paths (the tests use
`db.internal:5432` and a fake password). The 500/503 body is a fixed
sentence. The detail goes to the log with the request method and path. The
4xx bodies *are* specific, because they describe the client's own input.

**5. Degrading stays where the data is.**
NWS failure is handled in `WeatherService` (STALE/UNAVAILABLE) and in
`BusynessService` (a throwing signal → confidence 0). It is never an
HTTP-level concern. A new test proves the stronger version: even a *bug*
in the weather path (not a clean `NwsUnavailableException`) leaves
`/busyness` at 200. The raw `/courts/{id}/weather` endpoint has no other
signals to fall back on, so the same bug there is an honest 500.

ADR-011 in `docs/DECISIONS.md` records these.

## Things worth knowing

- **`doThrow().when(mock)` vs `when(mock.call()).thenThrow()`.** In
  `ErrorResponsesIT`, `@BeforeEach` stubs NWS to throw, and two tests
  re-stub it to throw something else. With `when(nws.forecastHourlyUrl(any()))`,
  the re-stub *calls* the method, which throws the first stub's exception
  before `.thenThrow` runs. `doThrow` sets up the stub without calling it.
- **No `@Nested` test classes** in the IT, on purpose. Nested classes
  can end up with a different Spring context key, meaning a second context
  and a second Postgres container. That's the trap ADR-010 warns about.
- **Known gap:** errors thrown *before* Spring MVC (in a servlet filter)
  never reach `@RestControllerAdvice`. They'd get Spring Boot's `/error`
  body instead. We have no custom filters, so nothing hits this today.
- **Jackson 3 detail:** custom fields like `courtId` appear at the top
  level only if the `ProblemDetail` Jackson mixin is registered. A Boot 4
  pre-release nested them under `"properties"` (spring-boot#47298). The
  tests assert `$.courtId` and `$.errors` at the top level, so a regression
  shows up as a test failure.

## Verification: what actually ran here

- **Did not run:** `./mvnw test` and `./mvnw verify`. Maven Central
  returned 403 through this environment's proxy, and there's no Docker
  socket. None of the 20 new tests ran. The code was not compiled against
  Spring. TDD's "watch it fail first" step was not possible either.
- **Did run:** `javac` over every source file with no classpath. The only
  errors were missing Spring/JUnit types (expected). No syntax errors.
- **Checked against docs, not a compiler:** `MethodValidationResult.getParameterValidationResults()`
  exists in Spring Framework 7.0 and isn't deprecated. The class-level
  `@Validated` vs built-in validation behaviour is from the Spring 7.0 MVC
  validation reference page.

**On your machine:** Docker Desktop running, then `cd api && ./mvnw verify`.
If something fails, likely causes in order: (1) a JSON detail, e.g.
whether `$.title` is present for 500s, or `$.instance` on the 404 test;
(2) the exact `detail` text Spring uses for type mismatches (tests only
check it contains `'lat'` / `'at'` / `'id'`); (3) a real bug. Read the
first failure before changing anything.

## Jargon

- **RFC 9457 / problem details:** a standard JSON shape for HTTP API errors (`type`, `title`, `status`, `detail`, `instance`, plus your own fields).
- **`@RestControllerAdvice`:** a class whose `@ExceptionHandler` methods apply to every controller, so error mapping lives in one place.
- **`ResponseEntityExceptionHandler`:** Spring base class with ready-made handlers for Spring MVC's own exceptions, all returning problem details.
- **Method validation:** checking constraint annotations on method parameters (here, `@DecimalMax("90") double lat`) before the method runs.
- **AOP proxy:** a wrapper object Spring puts around a bean to run extra logic (like validation) before and after its methods.
- **503 Service Unavailable:** "I can't serve this right now because of a temporary problem". Clients may retry. Contrast with 500: "something broke".
- **Information leakage:** exposing internal details (SQL, hosts, stack traces) in responses, which helps attackers map your system.

## Quiz

<details>
<summary>1. Postgres goes down. What does <code>/courts/best</code> return, and why that code rather than 500?</summary>

503 with a generic problem-details body. The Postgres call fails with
`CannotGetJdbcConnectionException`, a `DataAccessResourceFailureException`,
which the handler maps to 503. The request was valid and our code isn't
wrong. A dependency is temporarily missing, and 503 tells clients and
monitoring that retrying later is reasonable. A 500 would mean "bug", which
is a different page at 3 AM. Bad SQL is still a 500, because retrying can
never fix it.
</details>

<details>
<summary>2. Someone adds <code>@Validated</code> back to <code>CourtController</code>. What happens to <code>/courts?lat=95</code>?</summary>

It turns into a 500. A class-level `@Validated` makes Spring validate
through an AOP proxy, which throws `ConstraintViolationException` instead
of Spring MVC's `HandlerMethodValidationException`. Nothing maps that to
400, so it reaches the catch-all handler as an "unexpected" error. The
client's mistake looks like our crash, and it's logged at ERROR.
`ErrorResponsesIT.latitudeOutOfRangeIs400NamingTheParameter` fails, which
is why that test exists.
</details>

<details>
<summary>3. NWS is down. Why isn't that handled in <code>ApiExceptionHandler</code> like the database is?</summary>

Because NWS being down isn't a failed request. The product promise is
"still answer, with lower confidence". That decision needs domain
knowledge: which signal failed, its weight, whether a stale forecast is
cached. It's made in `WeatherService` and `BusynessService`. The database
is different: with no courts table there is no answer to degrade to, so it
is an HTTP error. Rule of thumb: degrade where the data is, and map to
HTTP only what truly can't be answered.
</details>

## Next

Session 8: multi-stage Dockerfile, so the API runs as a container in Compose.
