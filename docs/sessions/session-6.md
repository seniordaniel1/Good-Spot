# Session 6: Testcontainers integration tests against real Postgres

**Status:** built on `agent/v1`, 2026-12-09. 34 integration tests written.
They **did not run here**: this environment has no Docker daemon and Maven
Central is blocked, so `./mvnw verify` cannot start. The SQL they exercise
**was** run on a real Postgres 16 (see Verification). Run
`cd api && ./mvnw verify` with Docker Desktop running to get the real result.

## What was built

| File | Tests | What it proves that unit tests can't |
|---|---|---|
| `TestcontainersConfiguration` | – | Starts one `postgres:16-alpine` container and wires it into the DataSource via `@ServiceConnection`. |
| `IntegrationTest` (abstract base) | – | Full app + real Postgres + MockMvc; `NwsClient` is the only fake. Every IT extends it so the suite shares one context and one container. |
| `ApiApplicationIT` | 1 | The app starts and `/actuator/health` reports `db: UP`. Replaces session 1's `ApiApplicationTests`, which needed `docker compose up`. |
| `MigrationIT` | 7 | V1–V3 apply to an empty database in order; the 4 seed courts exist with lighting NULL; the CHECK constraints really reject lat 91, lng −181, 0 courts, 101% rain, and an hour that ends before it starts. |
| `court/CourtRepositoryIT` | 10 | The haversine SQL: seeded courts nearest-first with the right distances, radius cut-off exact to a metre, high-latitude box width, both sides of the antimeridian, tie order by id, empty result, and `lit` NULL/true/false mapping. |
| `weather/WeatherCacheRepositoryIT` | 6 | NUMERIC location keys found by exact equality; TIMESTAMPTZ round trips; refresh keeps the id and replaces hours without a primary-key clash; `[start, end)` lookup; NULL measurements stay NULL. |
| `weather/WeatherServiceIT` | 3 | With the real cache: first request fetches and stores, the second is served from Postgres (NWS called once); NWS down with nothing cached is `UNAVAILABLE`; NWS down with a 2-hour-old forecast is `STALE`. |
| `CourtsApiIT` | 7 | HTTP end to end: `/courts` JSON shape and order, empty array, unknown court 404, busyness still 200 with weather confidence 0 when NWS is down, `/courts/best` ranks and limit, radius 0 is 400. |

Build changes in `pom.xml`: three test-scope dependencies
(`spring-boot-testcontainers`, `testcontainers-junit-jupiter`,
`testcontainers-postgresql`, versions managed by Spring Boot) and the
`maven-failsafe-plugin`. Testcontainers is the dependency CLAUDE.md plans for
this session, so it isn't a new unplanned dependency. No production code changed.

README "Testing" section rewritten: `./mvnw test` = unit only, no Docker;
`./mvnw verify` = everything, needs Docker running but **not** `docker compose up`.

## Decisions (interview framing)

**1. Real Postgres in a container, not H2 and not the Compose database.**
H2 is an in-memory Java database with a "Postgres compatibility mode". It's
a different engine pretending. It wouldn't prove that our `asin(LEAST(...))`,
`ON CONFLICT ... DO UPDATE ... RETURNING`, NUMERIC equality or CHECK
constraint names behave as they will on RDS. The Compose database would be
real, but it's shared with manual testing (dirty data), has to be started by
hand, and isn't there in CI. Testcontainers gives a fresh, real, disposable
Postgres every run, at the same version as Compose and RDS. The cost: Docker
must be running, and the first run pulls an image.

**2. One container for the whole suite.** The container is a Spring `@Bean`
with `@ServiceConnection`, and every IT extends `IntegrationTest`, so they all
have identical configuration. Spring caches the application context by
configuration, so the suite starts **one** context and **one** Postgres. The
alternative, a `static @Container` field in each class, starts a container
per class (several seconds each). The trap: if one IT adds a different
`@MockitoBean` or property, it silently gets its own context and its own
container. That's why the mock lives in the base class.

**3. Isolation by rollback.** Tests that write rows are `@Transactional`.
Spring opens a transaction before the test and rolls it back after, so every
test starts from the migrated, seeded state. That's faster and simpler than
truncating tables. Tradeoff: nothing is ever committed, so commit-time
behaviour (deferred constraints, two transactions racing) isn't tested. We
have none today. (ADR-010.)

**4. Fake only what we don't own.** `NwsClient` is a `@MockitoBean`. NWS is
an external service, and a test that fails because api.weather.gov had a bad
minute says nothing about our code. Its HTTP handling is already tested by
`NwsClientTest` against a mock HTTP server. Everything else is real: wiring,
SQL, JSON, validation, transactions.

**5. Unit and integration tests split by name.** Surefire runs `*Test`
during `test`. Failsafe runs `*IT` during `integration-test`, then fails the
build in its `verify` step. So `./mvnw test` stays Docker-free and fast, and
CI (session 9) runs `./mvnw verify`.

**6. Test data far from New Jersey.** Courts inserted by
`CourtRepositoryIT` sit in Italy, the Arctic, the Pacific and Australia. The
four seeded Clifton courts can't get mixed into those results, and the
seeded-court tests don't depend on what other tests inserted.

**7. `failure-backoff=0s` in tests.** `WeatherService` remembers NWS failures
in memory for 5 minutes, and that memory lives in the shared context. Without
this, a test that makes NWS fail would stop the *next* test from calling NWS
for the same location. Backoff stays covered by the unit tests.

## Things worth knowing

- **The high-latitude test is the most valuable one.** At 70° N a degree of
  longitude is ~38 km, so a court 9.5 km east is 0.25° away. If
  `BoundingBox` forgot the `1/cos(latitude)` widening, the box would be ±0.09°
  wide and drop that court *before* haversine ever ran. That's a silent wrong
  answer, not an error. I ran the real SQL with exactly that bug, and it
  returned nothing.
- **Postgres stores microseconds; Java can have nanoseconds.** Tests use
  whole-second instants. One assertion compares the forecast hour rather than
  the whole report for this reason (see the comment in `WeatherServiceIT`).
- **Not covered yet, on purpose:** bad `lat` on `/courts` (e.g. 95) currently
  goes through `@Validated` method validation, and its HTTP status hasn't
  been pinned down. That's session 7 (error handling).

## Verification: what actually ran here

- **Did not run:** `./mvnw verify`. No Docker daemon (`/var/run/docker.sock`
  is missing), and Maven Central and Docker Hub return 403 through this
  environment's proxy. None of the 34 tests ran, and the Java **was not
  compiled**. The Boot 4 / Testcontainers 2 class names
  (`org.testcontainers.postgresql.PostgreSQLContainer`,
  `org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc`)
  were checked against the official docs, not against a compiler.
- **Did run:** the real migrations V1–V3 on a scratch PostgreSQL 16. The
  **exact SQL strings** were pulled out of `CourtRepository.java` and
  `WeatherCacheRepository.java` and run with every scenario the ITs assert.
  All matched: the four seeded distances (2.784092, 4.571342, 5.057585,
  6.679908 km, equal to an independent Python haversine to 6 decimals), the
  1 km edge (in at 1.001, out at 0.999), Arctic 9.507733 km, antimeridian
  0.555975 / 1.667926 km, tie order, rounded-key lookup, the `[start, end)`
  boundaries, NULL round trips, refresh without a key clash (with the session
  time zone set to New York), and all five CHECK constraint names in the
  error messages.
- **Mutation check on the SQL:** box without `cos(lat)` (Arctic court
  disappears), `ends_at >= :at` (18:00 suddenly finds an hour and 16:00 finds
  two), refresh without the DELETE (duplicate-key error), ordering by id
  instead of distance (wrong order). Each changes an outcome the tests assert.

**On your machine:** start Docker Desktop, then `cd api && ./mvnw verify`.
If something fails, the most likely causes, in order: a class or package name
I couldn't compile against; JSON details (`$.at` formatting under Jackson 3);
then real bugs. Read the first failure's message before changing anything.

## Jargon

- **Integration test:** tests several real pieces working together (here: Spring, SQL, Postgres, JSON) instead of one piece alone.
- **Testcontainers:** a Java library that starts real services (Postgres) in throwaway Docker containers for a test run, then removes them.
- **`@ServiceConnection`:** Spring Boot annotation that reads a container's host, port and credentials and plugs them into the app's DataSource automatically.
- **Application context caching:** Spring reuses one started app for every test class with the same configuration, so the expensive startup happens once.
- **Surefire / Failsafe:** Maven's two test runners. Surefire runs unit tests in `test`. Failsafe runs integration tests in `integration-test` and fails the build in `verify`, after cleanup has run.
- **MockMvc:** sends fake HTTP requests through the whole Spring MVC stack in-process, with no real network port.
- **`@MockitoBean`:** replaces one bean in the Spring context with a Mockito mock for tests.
- **Test transaction rollback:** with `@Transactional` on a test, Spring undoes all of the test's writes when it ends.
- **CHECK constraint:** a rule in the table definition (e.g. `lat BETWEEN -90 AND 90`) that the database enforces on every insert and update.
- **Antimeridian:** the ±180° longitude line, where longitude jumps from +180 to −180.

## Quiz

<details>
<summary>1. Why not use H2 for these tests? It's faster and needs no Docker.</summary>

H2 is a different database engine imitating Postgres. These tests exist to
prove that *our* SQL works on *Postgres*: `asin(LEAST(1, ...))`,
`ON CONFLICT ... RETURNING`, NUMERIC equality, TIMESTAMPTZ, CHECK constraint
names. A pass on H2 says little about RDS, and a failure might be H2's quirk
rather than ours. Testcontainers runs the same `postgres:16` image as Compose,
so a pass means something. The cost is Docker and a few seconds of startup,
paid once per run because the container is shared.
</details>

<details>
<summary>2. You add <code>@MockitoBean WeatherService</code> to one new IT class. The suite gets noticeably slower. Why?</summary>

Spring caches the application context by configuration, and a different set
of mocked beans is a different configuration. That class gets its own
context, which means its own Testcontainers Postgres and its own Flyway run.
The fix is to keep shared setup in `IntegrationTest`, or to accept the cost
knowingly for a test that truly needs a different setup.
</details>

<details>
<summary>3. Every test here rolls back. Name a bug that design can't catch.</summary>

Anything that only happens at COMMIT or across two transactions. Examples:
two requests refreshing the same location's weather at the same time (the
upsert's row lock is what serialises them), or a deferred constraint. Rolled-
back tests run in one transaction on one thread, so they never see either. To
test that, you'd write a non-transactional test that commits from two threads
and cleans up after itself.
</details>

## Next

Session 7: error handling. Unknown court → 404 with a consistent error body,
bad parameters → 400 (including the `@Validated` path noted above), NWS down
→ lower confidence but still a score. `CourtsApiIT` is where those tests go.
