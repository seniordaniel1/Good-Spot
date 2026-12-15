# Architecture Decisions

One entry per architectural decision, newest at the bottom. Written by Daniel.

Each entry answers four things:

- **Context** — what forced a decision here? What constraint or requirement?
- **Options** — what was actually on the table, including the one a reviewer
  would expect me to pick.
- **Choice** — what I picked.
- **Consequence** — what this costs me later, and what would make me revisit it.

The consequence line is the important one. A decision with no downside listed
means I haven't understood the tradeoff yet.

---

## ADR-001: Single repository for API and web

- **Date:** 2026-10-22
- **Status:** Accepted

**Context**

It's just me working on this. The timeline is four weeks. There is one
deployment target: the API on a single EC2 instance, the Angular build on S3
behind CloudFront. Both halves ship to places I control, on my schedule.

v1's definition of done says the project must run with one command from a
clean clone.

**Options**

- Two repositories, one per stack (`goodspot-api`, `goodspot-web`).
- One repository containing `api/` and `web/`.

**Choice**

One repo. I'm one developer and deployment is simpler working in one
codebase, but the deciding factor is the clean-clone requirement: splitting the
repo won't satisfy it. `docker-compose.yml` can only live in one of the two
repos, so cloning that repo gets you half an application and the one-command
start doesn't exist.

**Consequence**

CI time will increase. GitHub Actions triggers on a push to the repo, not to
a directory, so by default a one-line change in `web/` runs the whole Java test
suite including Testcontainers starting Postgres. Path filters are the fix if it
gets annoying.

<!-- TODO: what the monorepo costs that the split wouldn't. Think about what a
     new contributor sees and has to understand on day one. -->

I'd split when there's a second consumer of the API that I don't control —
another team's service, or something else. At that point the API isn't this web
app's backend any more, it's a product with its own versioning.

---

## ADR-002: JPA vs plain JDBC for data access

- **Date:** 2026-11-02
- **Status:** Accepted

**Context**

<!-- -->

**Options**

- Spring Data JPA / Hibernate.
- Plain JDBC via `JdbcClient` / `JdbcTemplate`.

**Choice**

<!-- JdbcClient. In your own words: what made it decisive? The prompts were
     that the data model has no associations, and that PostgreSQL is a gap you
     are deliberately closing in v1. -->

**Consequence**

<!-- What does this cost? Prompts: every insert and row mapper is hand-written
     and that grows with the schema; there is no free pagination; and JPA is
     what most Spring job descriptions expect, so you will be asked why not.
     Also: the haversine query in session 2 is hand-written SQL either way. -->

---

## ADR-003: Nearby-court search — bounding box in Java, haversine in SQL

- **Date:** 2026-12-05
- **Status:** Proposed — *Drafted by Claude — Daniel to review*

**Context**

- `GET /courts?lat=&lng=&radiusKm=` must return every court within a
  great-circle radius, nearest first.
- No PostGIS (CLAUDE.md constraint): position is two `DOUBLE PRECISION` columns.
- Haversine is a function of each row, so on its own it forces a full table scan.

**Options**

- Haversine only, in SQL — simplest; scans every row.
- Bounding box + haversine, box computed in SQL — one statement; box math
  duplicated as SQL expressions, hard to unit-test.
- Bounding box computed in Java (`BoundingBox`), bound as four parameters;
  haversine in SQL. ← chosen
- Haversine in Java after loading candidates — moves rows over the wire just to
  throw most away, and `ORDER BY`/`LIMIT` can no longer happen in the database.
- PostGIS `ST_DWithin` with a GiST index — ruled out by the constraint.

**Choice**

- Box in Java, haversine in SQL. The box is plain `BETWEEN` ranges the
  `(lat, lng)` index can serve (confirmed with `EXPLAIN`: Index Scan on
  `court_lat_lng_idx`); the box math is a pure function covered by unit tests.
- Box is conservative: longitude extent uses `cos()` of the poleward edge.
- Box reaching a pole or crossing ±180° falls back to all longitudes —
  correct, less selective.

**Consequence**

- With 4 seeded rows Postgres will sequential-scan anyway; the index only pays
  off at OSM-import scale (v2). Nothing has been measured at that scale.
- Antimeridian fallback scans a full latitude band; fine for NJ, wrong choice
  for a global product (split into two ranges instead).
- Revisit if v2 imports courts nationally: measure, then consider PostGIS or a
  geohash column.
- <!-- Daniel: in your own words, why compute the box in Java rather than SQL? -->

---

## ADR-004: Weather cache in Postgres, with stale fallback

- **Date:** 2026-12-06
- **Status:** Proposed — *Drafted by Claude — Daniel to review*

**Context**

- Every busyness request (session 4) needs weather for several courts.
- NWS is free and official but has no SLA, asks clients to be gentle, and
  only changes the hourly forecast about once an hour.
- CLAUDE.md non-negotiable: every external call is cached and fails without
  taking down the request.

**Options**

- No cache — simplest; one page load = several NWS calls, NWS outage = our outage.
- In-memory cache (`ConcurrentHashMap`, or Caffeine) — fast, no schema; lost on
  every restart/redeploy, so each deploy starts cold. Caffeine is a new dependency.
- Postgres cache, raw NWS JSON in a JSONB column — one row per place; "hour
  containing T" has to be dug out of JSON.
- Postgres cache, normalised: `weather_location` + one `weather_hour` row per
  forecast hour. ← chosen

**Choice**

- Normalised tables (V3). Key is the point rounded to 4 decimal places, which
  is NWS's own precision, stored as `NUMERIC` so `=` is exact.
- Freshness rules: younger than 1 h → FRESH, no call. Older → refetch. NWS
  failing → serve up to 12 h old as STALE, beyond that UNAVAILABLE. After a
  failure, back off 5 min for that location.
- Refresh is one transaction; the upsert runs first so it locks the location
  row and serialises concurrent refreshes (verified: without that ordering, a
  second concurrent refresh fails on the primary key).

**Consequence**

- ~156 rows rewritten per location per hour — trivial at 4 courts.
- Two courts in the same NWS grid cell but >11 m apart are cached twice.
  Keying on the NWS grid (office, x, y) would dedupe; not worth it yet.
- Backoff state is in memory, so it resets on restart (one extra NWS attempt).
- 1 h / 12 h / 5 min are judgement calls, not measured. They live in config.
- <!-- Daniel: in your own words, why Postgres over in-memory here? -->

---

## ADR-005: NWS client — RestClient, hand-written rate limiter, no new dependencies

- **Date:** 2026-12-06
- **Status:** Proposed — *Drafted by Claude — Daniel to review*

**Context**

- Need: User-Agent on every call, short timeouts, rate limiting, and every
  failure turned into "weather unknown", never a 500.
- "Ask me before adding a major dependency."

**Options**

- HTTP: `RestClient` (Spring, synchronous) ← chosen / `WebClient` (reactive —
  pulls in WebFlux for an app that is otherwise blocking) / Spring HTTP
  interface (`@HttpExchange`, nice for big APIs; we call two endpoints) /
  raw `java.net.http.HttpClient` (no JSON mapping, no test support).
- Rate limit + resilience: Resilience4j or Bucket4j (complete, but a new
  dependency each) / a ~40-line `RateLimiter` that spaces calls and refuses
  instead of queueing past 2 s ← chosen.
- Transport: JDK `HttpClient` under `RestClient` via `JdkClientHttpRequestFactory`
  ← chosen; no Apache/OkHttp dependency.

**Choice**

- `RestClient` bean dedicated to NWS (base URL, User-Agent, Accept, 3 s
  connect / 5 s read timeouts). `NwsClient` wraps every failure as
  `NwsUnavailableException`; `WeatherService` decides what to do about it.
- The forecast URL NWS returns is only followed if it is on `api.weather.gov`
  (don't let a response body steer the server to another host).

**Consequence**

- No circuit breaker or retry metrics; the per-location backoff is a crude
  circuit breaker. Resilience4j is the upgrade if a second upstream appears.
- The limiter is per JVM; two EC2 instances would each allow the full rate.
  v1 has one instance.
- <!-- Daniel: why refuse after 2 s rather than queue until it's our turn? -->

---

## ADR-006: Busyness model — additive push from neutral, confidence as evidence share

- **Date:** 2026-12-07
- **Status:** Proposed — *Drafted by Claude — Daniel to review*

**Context**

- No public source measures court busyness; v1 combines four weak signals
  (day/time, weather, daylight, holidays).
- CLAUDE.md: each signal returns a normalised `BusynessSignal` (value, weight,
  confidence); adding/removing a signal must not touch scoring; a failed
  source lowers confidence but still yields a score.

**Options**

- Weighted average of per-signal busyness estimates (each signal says "how
  busy, 0–1") — familiar; neutral signals drag the result toward their
  chosen number; a missing signal changes the mix.
- Multiplicative: baseline × weather factor × light factor … — "dark ⇒ empty"
  falls out naturally; the baseline signal is special, so the scorer must
  know which signal is which.
- Additive: `score = clamp(0.5 + Σ value·weight·confidence, 0, 1)`,
  `confidence = Σ weight·confidence / Σ weight` ← chosen
- A trained model — needs labelled observations; that is v2 field validation.

**Choice**

- Additive. Value ∈ [−1, 1] (0 = no effect), weight from config (trust in
  this kind of evidence), confidence per reading (trust in this reading).
- Missing/failed signal = confidence 0 → pushes nothing, still counts in the
  confidence denominator.
- Signals are Spring beans injected as `List<Signal>`; the scorer is a pure
  function that never names one. A throwing signal is caught per-signal.

**Consequence**

- No hard veto: "dark and unlit" only empties a court if the daylight weight
  is large enough. With unknown lighting (all seeded courts) the push is small.
- Confidence is evidence coverage, not accuracy. Nothing is calibrated; no
  accuracy claims until v2 measures them.
- All weights and curves are hand-picked. Upside of the linear form: v2 can
  fit them (e.g. logistic regression on field observations).
- <!-- Daniel: in your own words, why additive over a weighted average? -->

---

## ADR-007: Ranking — 0.7 busyness / 0.3 distance, distance scaled by search radius

- **Date:** 2026-12-07
- **Status:** Proposed — *Drafted by Claude — Daniel to review (CLAUDE.md
  says these weights are your design decision)*

**Context**

- `GET /courts/best` must order courts by "where should I go", blending
  predicted busyness with haversine distance. Weights live in config.

**Options**

- Weights: busyness-heavy (0.7/0.3) ← chosen default / equal (0.5/0.5) /
  distance-heavy (0.3/0.7).
- Distance scaling: by search radius ← chosen / by farthest court returned
  (a court's score then depends on which other courts are present) / raw km
  (different units from busyness, so weights stop meaning anything).
- Fold confidence into rank (shrink busyness toward 0.5 when unsure) / leave
  it out and return it alongside ← chosen.

**Choice**

- `rankScore = (wB·(1−busyness) + wD·(1−dist/radius)) / (wB+wD)`; ties →
  closer, then lower id. Weights in `goodspot.ranking`.

**Consequence**

- 0.7/0.3 says a quiet court a few km farther beats a packed one next door —
  the product's premise — but is not measured; field data (v2) should tune it.
- Larger `radiusKm` makes every court look relatively closer, so the same two
  courts can swap order between a 5 km and a 50 km search.
- Unsure scores aren't penalised in rank; the client must show confidence.
- <!-- Daniel: your weights and why. Would you walk 2 extra km to skip a wait? -->

---

## ADR-008: Sun times computed locally; holidays as rules, not a dated list

- **Date:** 2026-12-07
- **Status:** Proposed — *Drafted by Claude — Daniel to review*

**Context**

- Daylight and holiday signals need sunrise/sunset and a holiday calendar.
- CLAUDE.md: no new data source or major dependency without asking.

**Options**

- Sun: sunrise-sunset API (new external call: caching, rate limits, failure
  modes) / a solar library (new dependency) / ~60 lines of the standard
  sunrise equation ← chosen.
- Holidays: holiday API (external call) / a static dated list in a file
  (goes stale every January) / rules like "4th Thursday of November" ← chosen.

**Choice**

- `SunCalculator` (Wikipedia "sunrise equation", NOAA-derived). Checked
  against the Python `astral` library: within ~2 min at mid-latitudes.
- `HolidayCalendar`: 11 federal holidays + day after Thanksgiving, with
  observed weekdays; each sorted into major day off / partial day off / family.

**Consequence**

- Our own code to maintain and test, but no network, key, or failure mode.
- Ignores elevation and terrain (a minute or two) — irrelevant to a 1-hour ramp.
- US-only, and the holiday "kinds" are behavioural guesses, not data.
- <!-- Daniel: why compute rather than call an API here, when we DO call NWS? -->

---

## ADR-009: Unit-test strategy — hand-computed numbers, fakes over mocks, mocks only for glue

- **Date:** 2026-12-08
- **Status:** Proposed — *Drafted by Claude — Daniel to review*

**Context**

- Session 5: unit tests for scoring and ranking. CLAUDE.md makes testing
  first-class and forbids mocking Postgres in integration tests (session 6).
- The scorer and ranker are pure functions; `BusynessService` and
  `BestCourtsService` are thin glue around them.

**Options**

- Expected values: hand-computed with the arithmetic in a comment ← chosen /
  "snapshot" whatever the code currently returns (locks in bugs) /
  property-style checks only (e.g. "score stays in 0..1"), which miss wrong formulas.
- Test doubles for `Signal`: Mockito mocks / small hand-written fakes ← chosen
  (a three-method interface; a fake reads like the behaviour it stands in for).
- `BestCourtsService`: Mockito for the repository and busyness service ← chosen,
  because those are concrete classes with I/O, and this test only checks wiring /
  a Spring context with a real database (that is session 6's job, not a unit test).

**Choice**

- Pure core tested directly with worked numbers; fakes for interfaces; Mockito
  only at the I/O boundary of the glue class.
- Tests checked by mutation: 15 deliberate one-line bugs in the production
  code, each caught by at least one test (see session-5.md).

**Consequence**

- Changing a weight or formula on purpose means updating worked numbers in
  tests. That is intended: the tests document the model.
- Mocks in `BestCourtsServiceTest` can drift from the real repository's
  behaviour. Session 6's Testcontainers tests are the guard against that.
- No coverage tool yet, so no coverage percentage anywhere (CLAUDE.md: no
  invented numbers). JaCoCo could be added in CI (session 9) if you want one.
- <!-- Daniel: why are fakes better than mocks for Signal but not for CourtRepository? -->

## ADR-010: Integration tests — one shared Testcontainers Postgres, real everything except NWS

- **Date:** 2026-12-09
- **Status:** Proposed — *Drafted by Claude — Daniel to review*

**Context**

- Session 6. CLAUDE.md: integration tests use Testcontainers against real
  Postgres, not mocks. The SQL (haversine, NUMERIC keys, TIMESTAMPTZ, upsert,
  CHECK constraints) is exactly what unit tests and mocks cannot check.
- `./mvnw verify` previously needed `docker compose up` first
  (`ApiApplicationTests` connected to the Compose database).

**Options**

- Test database: real Postgres in Docker via Testcontainers ← chosen /
  H2 in-memory "Postgres mode" (different SQL engine; would not run our
  `asin`/`LEAST`/`ON CONFLICT` the same way, and CLAUDE.md rules it out) /
  the developer's Compose Postgres (shared state, has to be started by hand,
  not available in CI).
- Container lifecycle: `@Bean @ServiceConnection` in a `@TestConfiguration`,
  shared through one base class ← chosen (one container per Spring context,
  and every IT shares the same context) / a `static @Container` field per test
  class (one container per class, slower) / Testcontainers "reusable"
  containers (survive between runs, but leak state and need opt-in config).
- Test isolation: `@Transactional` rollback per test ← chosen / delete or
  truncate tables after each test / a fresh container per class.
- NWS: Mockito `@MockitoBean NwsClient` ← chosen / WireMock HTTP server (would
  be a new dependency; NwsClient's HTTP is already covered by `NwsClientTest`) /
  the real api.weather.gov (flaky, and against NWS's request to not hammer it).
- Where ITs run: Maven Failsafe on `*IT` classes in `verify` ← chosen /
  everything in Surefire (`./mvnw test` would then need Docker).

**Choice**

- One `postgres:16-alpine` container (same image as Compose) for the whole
  IT suite, Flyway migrating it from empty, `@Transactional` rollback, NWS
  mocked, Failsafe for `*IT`.

**Consequence**

- `./mvnw verify` needs Docker running (locally and in CI). GitHub's
  ubuntu runners have Docker, so session 9 can run these as-is.
- `@Transactional` rollback means a test never sees a real COMMIT. A bug that
  only shows at commit time (a deferred constraint, or two transactions
  racing) would not be caught. None exist today; revisit if they do.
- The in-memory NWS backoff map lives in the shared context, so ITs set
  `failure-backoff=0s`. Backoff itself is covered only by unit tests.
- One shared context means a test that changes app state outside the
  database (caches, mocks not reset) could affect another. Mockito resets the
  `NwsClient` mock after each test.
- <!-- Daniel: why roll back instead of truncating tables? When would you switch? -->

---

## ADR-011: Error handling — RFC 9457 problem details from one central handler

- **Date:** 2026-12-10
- **Status:** Proposed — *Drafted by Claude — Daniel to review*

**Context**

- Session 7. Each controller built its own 404 with `ResponseStatusException`.
  `BestCourtsController` built its own 400s. Annotation-validated parameters
  went through class-level `@Validated`, which (per the Spring docs) uses
  AOP-proxy validation and throws `ConstraintViolationException`. Nothing
  mapped that, so it became a 500.
- CLAUDE.md: a failing data source lowers confidence and must not fail the
  request.

**Options**

- Error body: RFC 9457 problem details (`ProblemDetail`) ← chosen / a custom
  `{error, code}` JSON / Spring Boot's default `/error` body.
- Where mapping lives: one `@RestControllerAdvice` extending
  `ResponseEntityExceptionHandler` ← chosen / `ResponseStatusException` in
  each controller / `@ResponseStatus` on each exception class.
- Parameter validation: Spring MVC built-in method validation (no
  class-level `@Validated`) ← chosen / keep `@Validated` and add a
  `ConstraintViolationException` handler.
- Database unreachable: 503 ← chosen / 500 like any other failure.

**Choice**

- Domain exceptions (`CourtNotFoundException`, `InvalidRequestParameterException`)
  that don't know HTTP, mapped in `ApiExceptionHandler`. 404 + `courtId`,
  400 + `errors[]`, 503 for connection-level database failures, 500 for
  everything else. 5xx bodies never contain exception text.
- NWS failures stay out of this layer: degraded in `WeatherService` /
  `BusynessService`.

**Consequence**

- One place answers "what can this API return?". The Angular client
  (session 10) parses one error shape.
- A reader of a controller sees `throw new CourtNotFoundException(id)`, not
  the status code, so you have to know the advice exists.
- Errors raised in servlet filters bypass the advice and get Boot's `/error`
  body. There are no custom filters today. Revisit if one is added (e.g. v2
  API keys).
- The 503/500 split depends on Spring's exception translation classifying
  connection failures as `DataAccessResourceFailureException`. A new failure
  type that slips through shows up as a 500, which is the safe direction.
- <!-- Daniel: why 503 for the database but 200-with-lower-confidence for NWS? -->

---

## ADR-012: Container image — multi-stage build, layered jar, non-root JRE

- **Date:** 2026-12-11
- **Status:** Proposed — *Drafted by Claude — Daniel to review*

**Context**

- Session 8. CLAUDE.md: "everything runs locally via `docker compose up`",
  and the definition of done is one command from a clean clone. Until now
  the API needed a local JDK.
- The same image is what ECR stores and EC2 runs (sessions 13, 16), so
  push/pull size and container security carry over to AWS.
- Learning Docker is an explicit v1 goal. A tool that hides the Dockerfile
  routes around it.

**Options**

- How the jar gets built: multi-stage Dockerfile that compiles inside Docker
  ← chosen / copy a host-built jar / Buildpacks (`spring-boot:build-image`) /
  Jib.
- Runtime base: `eclipse-temurin:21-jre-noble` ← chosen / JDK image /
  Alpine JRE / distroless Java.
- Jar layout: Spring Boot layered extract, one `COPY` per layer ← chosen /
  the fat jar as one file.
- User: dedicated non-root uid 10001 ← chosen / default root.
- Health: `HEALTHCHECK` on `/actuator/health` in the image ← chosen / only
  in Compose / none.
- Base image pinning: by tag ← chosen / by digest.

**Choice**

- Three stages (build → extract → runtime). Only the JRE and the extracted
  layers ship. Tests are skipped inside `docker build` (`-DskipTests`); they
  run in CI.
- Runs as uid 10001 with read-only, root-owned app files.
- Heap capped at 75% of container memory via `JAVA_TOOL_OPTIONS`.
- Compose `api` service waits for a healthy `db` and gets `db:5432` and the
  credentials from environment variables.

**Consequence**

- A clean clone needs only Docker. The runtime image has no compiler, no
  Maven and no source.
- Code-only deploys move only the application layer.
- In CI the code compiles twice (tests, then the image). Acceptable until
  measured otherwise; session 16 could feed the CI jar into the image.
- An image can be built from untested code. Session 16's test → build → push
  order is what prevents shipping one.
- Tag pinning means rebuilds pick up base-image patches, but two builds of
  the same commit can differ. Digest pinning + an update bot is the
  reproducible alternative.
- Docker restarts on exit, not on `unhealthy`. Something else has to act on
  the healthcheck in production (revisit in session 13).
- <!-- Daniel: why not distroless, and what would make you switch? -->
- <!-- Daniel: what's the risk of running the container as root on EC2? -->

---

## ADR-013: CI — GitHub Actions running the full verify plus a container smoke test

- **Date:** 2026-12-12
- **Status:** Proposed — *Drafted by Claude — Daniel to review*

**Context**

- Session 9. CLAUDE.md: GitHub Actions for CI/CD; testing is first-class;
  definition of done includes "CI/CD green".
- Until now nothing had been compiled outside a developer machine, and the
  agent's environment can't reach Maven Central. Sessions 2–8 had never run.
- The repo is public, so PRs can come from forks.

**Options**

- What CI runs: unit tests only / GitHub `services: postgres` + CI profile /
  full `./mvnw verify` with Testcontainers on the runner ← chosen.
- Image check: none until CD / `docker build` only / full
  `scripts/smoke-test.sh` (Compose up + HTTP checks) ← chosen.
- Job layout: one job / two parallel jobs / two jobs, smoke after tests ←
  chosen.
- Triggers: push to main + PRs / push on every branch + fork PRs only ←
  chosen.
- Action pinning: major tag (`@v5`) ← chosen / full commit SHA.

**Choice**

- `.github/workflows/ci.yml`: job `test` runs `./mvnw -B -ntp verify` on JDK
  21 with the Maven cache. Job `container` runs the smoke test after it.
- Token is `contents: read`. One run per branch, newer cancels older.
  20-minute timeouts. Test reports uploaded on failure.

**Consequence**

- CI proves the same thing a clean clone would: it compiles, 155 unit + 49
  integration tests pass, the image builds and serves (first green run
  48975943889).
- Every push pays for Postgres image pulls and two VM starts. Today's runs
  took 35–45 s for tests and 52–57 s for the smoke job. Path filters once
  `web/` exists, if it matters.
- Tag-pinned actions trust their owners not to move the tag maliciously.
  SHA pins + Dependabot is the hardening step.
- CI doesn't block a merge by itself. That needs a ruleset on `main`
  requiring these checks (a repo setting, left to Daniel).
- Smoke tests now assert on HTTP status, not response text. First-run
  lesson: the old check depended on JSON key order.
- <!-- Daniel: why Testcontainers in CI rather than a services: container? -->
- <!-- Daniel: what would you change before letting CI deploy (session 16)? -->

---

## ADR-014: How the browser reaches the API — same origin through a proxy, no CORS

- **Date:** 2026-12-13
- **Status:** Proposed — *Drafted by Claude — Daniel to review*

**Context**

- Session 10. The Angular page runs on one origin (`localhost:4200` locally,
  CloudFront later) and the API on another (`localhost:8080`, EC2 later).
- Browsers block a page from reading responses from a different origin unless
  that server sends CORS headers allowing it.
- The API has no CORS configuration today and no authentication.

**Options**

- CORS on the API (`@CrossOrigin` / a `WebMvcConfigurer`) allowing the web
  origin, with absolute API URLs in the web app.
- Same origin locally: `ng serve` forwards `/courts` to `:8080`
  (`proxy.conf.json`), and the web app uses relative URLs ← chosen for v1
  locally.
- Same origin when deployed: CloudFront routes `/courts*` to the EC2 origin
  and everything else to S3 (proposed for session 14, not decided yet).

**Choice**

- Relative URLs (`/courts/best`) in `CourtsApi`; `proxy.conf.json` wired into
  `angular.json`'s `serve` target. No CORS configuration on the API.

**Consequence**

- No CORS code to get wrong or to widen by accident (`allowedOrigins("*")`
  is a common interview red flag). No preflight `OPTIONS` requests.
- The proxy exists only in `ng serve`. A production build served any other
  way needs something in front that does the same routing, so session 14 must
  either add the CloudFront path behaviour or fall back to CORS on the API.
- If a second consumer on another origin ever needs the API (a mobile app
  doesn't; another website does), CORS comes back.
- <!-- Daniel: explain in one sentence what CORS protects, and whom. -->
- <!-- Daniel: which would you pick in session 14, and what does it cost? -->

---

## ADR-015: Web app structure and tests — one page, RxJS for requests, Vitest with fakes

- **Date:** 2026-12-13
- **Status:** Proposed — *Drafted by Claude — Daniel to review*

**Context**

- Session 10: "minimal Angular page: ranked courts with busyness and
  confidence". Angular latest stable, strict mode on. Testing is first-class.
- Angular 22's CLI generates standalone components, zoneless change
  detection, and Vitest (in jsdom) as the unit test runner.

**Options**

- State: plain subscribes setting fields / an NgRx-style store / a `Subject`
  of searches piped through `switchMap` into a signal (`toSignal`) ← chosen.
- Routing: Angular Router with one route / no router until a second page ←
  chosen.
- Ranking: re-sort or re-score in the browser / display the API's order
  unchanged ← chosen.
- Test runner: Vitest + jsdom (the CLI default) ← chosen / Karma + real
  Chrome (deprecated by Angular) / Playwright end-to-end tests.
- Test doubles: a mocking library / hand-written fakes ← chosen (same as
  ADR-009 for the API).

**Choice**

- `CourtsApi` (HTTP + error wording), `Geolocator` (browser location as an
  Observable), pure `format.ts` helpers, and one `BestCourts` component whose
  results are a discriminated union: loading | loaded | failed.
- `switchMap` cancels an in-flight request when a new search starts;
  `catchError` inside it means one failure doesn't end the stream.
- Strict TypeScript and `strictTemplates` set explicitly in `tsconfig.json`.

**Consequence**

- Ranking logic exists in exactly one place (the API), so the page can't
  disagree with `GET /courts/best`.
- The response type `BestCourt` is hand-copied from `BestCourtResponse`; a
  renamed Java field breaks the page silently until a test catches it.
  Generating types from the OpenAPI spec (session 17) removes this.
- jsdom isn't a real browser: layout, the native date picker and real
  geolocation aren't tested. An end-to-end test (Playwright) against the
  running stack would cover them and is not in v1's plan.
- No NgRx: one page with one request doesn't justify a store; revisit if
  state is shared across pages.
- <!-- Daniel: why switchMap and not mergeMap or concatMap here? -->

---

## ADR-016: How people and the CLI reach AWS — IAM user with MFA, `aws login`, no access keys

- **Date:** 2026-12-14
- **Status:** Proposed — *Drafted by Claude — Daniel to review*

**Context**

- Session 11. CLAUDE.md: never use root for daily work; an IAM user with MFA
  exists before any other resource.
- One person, one AWS account, no AWS Organization.
- The CLI needs credentials from session 12 on.

**Options**

- Daily identity: root (ruled out) / IAM user with MFA ← chosen / IAM
  Identity Center (SSO) user, which AWS now recommends for people.
- CLI credentials: long-lived access keys in `~/.aws/credentials` / `aws
  login` (AWS CLI 2.32+, short-lived credentials from a browser sign-in) ←
  chosen / Identity Center `aws sso login`.
- Permissions: `AdministratorAccess` via an `admins` group ← chosen / a
  hand-written least-privilege policy for the human.

**Choice**

- IAM user `daniel-admin` in group `admins` (`AdministratorAccess`), MFA on
  the user and on root, no access keys for either. CLI via `aws login`.
- Machines get their own narrow roles later: EC2 instance role (session 13),
  GitHub Actions OIDC role (session 16).

**Consequence**

- No long-lived secret on the laptop to leak; CLI sessions end after at most
  12 hours.
- Identity Center would be the answer with a second person or second account;
  it needs AWS Organizations and is more setup than one user justifies.
- The human has full admin. Mistakes aren't blocked by policy, only by MFA,
  the budget and care.
- `aws login` is recent (late 2025); older tutorials and tools assume access
  keys.
- <!-- Daniel: why is an access key in ~/.aws/credentials worse than a
     password + MFA, in one sentence? -->
- <!-- Daniel: when would you move to Identity Center? -->

---

## ADR-017: Cost guardrails — AWS Budget first, CloudWatch billing alarm as backstop, one region

- **Date:** 2026-12-14
- **Status:** Proposed — *Drafted by Claude — Daniel to review*

**Context**

- CLAUDE.md: a billing alarm exists before any other resource; be blunt about
  cost.
- From session 12 on, RDS and EC2 bill by the hour whether used or not.
- Billing metrics exist only in us-east-1.

**Options**

- AWS Budget only / CloudWatch billing alarm only / both ← chosen.
- Thresholds: an allowance (e.g. $10/month) / a tripwire: $1 budget that
  alerts on the first $0.01 of after-credit spend, and a $1 alarm ← chosen,
  because Daniel wants $0 out of pocket (2026-12-14).
- Region: us-east-1 for everything ← chosen / another US region (e.g.
  us-east-2).
- Automatic budget actions (e.g. attach a deny policy at 100%) / email only ←
  chosen.

**Choice**

- Budget `goodspot-monthly` as the primary alert (forecasts, emails without
  SNS, chooses whether credits count; they do, so it tracks out-of-pocket
  cost).
- Alarm `billing-over-1-usd` on `EstimatedCharges` in us-east-1 → SNS topic
  → email, as an independent backstop.
- All resources in us-east-1.
- `scripts/aws/check-account-baseline.sh` verifies all of it, read-only.

**Consequence**

- Alerts are notifications, not limits: AWS keeps charging until something
  is deleted. Billing data lags by hours, so a mistake can run for a while.
- Two alerting paths to maintain, and the SNS email must be confirmed or the
  alarm is silent.
- One region keeps teardown simple; there's no multi-region resilience (not a
  v1 goal).
- $0 out of pocket means every later resource must fit the free tier or
  credits; a Free-plan account is the only hard guarantee (no charges until
  upgrade). Budgets with credits netted out stay quiet while credits burn,
  so credits remaining has to be checked by hand.
- <!-- Daniel: in one sentence, why a tripwire instead of an allowance? -->
- <!-- Daniel: why not a budget action that stops resources automatically? -->

---

## ADR-018: RDS — one private, single-AZ micro instance, reached by security group

- **Date:** 2026-12-15
- **Status:** Proposed — *Drafted by Claude — Daniel to review*

**Context**

- v1 needs Postgres on AWS. CLAUDE.md fixes RDS; the settings are open.
- Goal is $0 out of pocket, so it must fit credits or the legacy free tier.
- The data can be rebuilt: Flyway seeds the courts, weather is a cache.

**Options**

- Availability: Single-AZ ← chosen / Multi-AZ (a standby, twice the cost).
- Reachability: no public address ← chosen / public address limited to a home
  IP.
- Firewall source: the API's security group ← chosen / the server's IP.
- Network: default VPC ← chosen / a custom VPC with private subnets.
- Admin access: temporary CloudShell inside the VPC ← chosen / a jump server /
  opening the database to a home IP.
- Passwords: Parameter Store SecureString (free) ← chosen / Secrets Manager
  ($0.40 per secret per month, adds automatic rotation).

**Choice**

- `db.t4g.micro`, PostgreSQL 16, 20 GB gp2 with autoscaling off, encrypted,
  1-day backups, deletion protection on.
- `scripts/aws/check-rds.sh` compares the real instance with these settings.

**Consequence**

- About $14/month at list price, paid by credits or the legacy free tier.
- Downtime if the zone fails or during patching; up to a day of backups only.
- The database can't be reached from a laptop, even for debugging.
- The default VPC's subnets are public, so there is one network layer fewer
  than a company setup would have.
- Passwords don't rotate by themselves.
- <!-- Daniel: what would make you pay for Multi-AZ? -->
- <!-- Daniel: when is Secrets Manager worth $0.40 a month? -->

---

## ADR-019: The API has its own database role, not the RDS master user

- **Date:** 2026-12-15
- **Status:** Proposed — *Drafted by Claude — Daniel to review*

**Context**

- RDS creates one master user, which can create roles and databases.
- The API runs Flyway at startup, so its role must be able to create tables.

**Options**

- API uses the master user: no setup, but a leaked app password controls the
  whole server.
- One app role that owns only the `goodspot` database ← chosen.
- Two roles, one for migrations and one for reading and writing: tightest, but
  needs a separate migration step in the deploy.

**Choice**

- Role `goodspot` owns database `goodspot`. Created once by
  `scripts/aws/rds-bootstrap.sql`, which contains no password.

**Consequence**

- A leaked app password can damage this database but not create roles, create
  databases or read others.
- It can still drop its own tables. The two-role split would prevent that.
- One manual step when a new instance is made. In v2, Terraform has to cover it.
- <!-- Daniel: when would you split the migration role from the app role? -->
