# GoodSpot

[![CI](https://github.com/seniordaniel1/Good-Spot/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/seniordaniel1/Good-Spot/actions/workflows/ci.yml)

Finds the best pickleball court to go to right now — factoring in how busy it's
likely to be, not just how close it is.

> **Status: in development.** The API and the web page run locally. Nothing is
> deployed to AWS yet; the setup steps and checks for it are in the repo. This
> README is filled in as the project is built; see the Roadmap.

## The problem

Pickleball courts are first-come-first-served and unevenly busy. "Nearest court"
is the wrong answer when the nearest court has eight people waiting on it at 6pm.
The question GoodSpot answers is: *where should I go at 6pm today so I can
actually get on a court?*

## The hard part

There is no reliable public source for how busy a court is. Google's "popular
times" is not available through the Places API and is scrape-only and fragile.

So GoodSpot combines several weak but free public signals — day and time,
weather and wind, daylight, holidays — each with its own reliability weight,
into a single busyness forecast plus a **confidence score**. If a signal source
fails, confidence drops and the product still returns an answer.

## Architecture

<!-- Diagram goes here (session 17). -->

| Piece | Stack | Responsibility |
|---|---|---|
| `api/` | Java 21, Spring Boot 4 | Courts, signals, busyness scoring, ranking, OpenAPI |
| `web/` | Angular, TypeScript | Ranked list of nearby courts with busyness and confidence |
| Database | PostgreSQL | Courts, cached weather, computed scores |

Deployed on AWS: RDS, EC2, ECR, S3 + CloudFront, CloudWatch. Every AWS resource
is documented in [`docs/AWS.md`](docs/AWS.md), including its monthly cost and
how to delete it.

AWS account setup (session 11) comes before any of that: root MFA, an IAM user
with MFA, a budget and a billing alarm. Steps are in `docs/AWS.md`. To confirm
the account is ready (read-only, needs AWS CLI 2.32+ and `aws login`):

```
scripts/aws/check-account-baseline.sh
```

Postgres runs on RDS (session 12): a private, single-AZ `db.t4g.micro`. After
following the steps in `docs/AWS.md`, compare the real instance with the
documented settings (also read-only):

```
scripts/aws/check-rds.sh
```

The API gets its own database role, created by `scripts/aws/rds-bootstrap.sql`,
and never uses the RDS master password.

## Running locally

### Everything in containers (one command)

Requires only [Docker](https://docs.docker.com/get-docker/) (Docker Desktop on
Windows/macOS). No JDK needed.

```
docker compose up --build
```

This starts Postgres, builds the API image from `api/Dockerfile` and runs it.
The API waits for Postgres to be healthy, runs the Flyway migrations, and
listens on http://localhost:8080. The first build downloads Maven and every
dependency, so it is slow; later builds reuse a local cache.

Check it from another terminal -- `db` must be `UP`:

```
curl http://localhost:8080/actuator/health
```

Or run the smoke test, which builds, starts, waits for both containers to be
healthy and checks health, seeded courts, scoring, the 404 path, the non-root
user and that Actuator exposes nothing extra (Git Bash on Windows):

```
scripts/smoke-test.sh
```

Stop and keep your data:

```
docker compose down
```

`docker compose down -v` also deletes the `pgdata` volume, resetting the
database to empty.

### API from your IDE, Postgres in Docker (day-to-day development)

Requires Docker, and Java 21 on PATH. Maven comes from the wrapper.

```
docker compose up -d db
cd api && ./mvnw spring-boot:run
```

Starting only `db` leaves host port 8080 free for the app you run yourself.
If the `api` container is already running, `docker compose stop api` first.

### The web app (Angular)

Requires [Node.js](https://nodejs.org/) 22 LTS or newer, and the API running on
port 8080 by either of the two ways above.

```
cd web
npm ci          # first time, or after package-lock.json changes
npm start       # http://localhost:4200
```

The page asks the API for the best courts near Clifton, NJ right now and lists
them, best first, with each court's busyness and the confidence behind it.
"Use my location" searches from the browser's position instead (the browser
asks permission; the position is used for that one search and not stored).

The browser only ever talks to `localhost:4200`. The dev server forwards any
request under `/courts` to `http://localhost:8080` (see `web/proxy.conf.json`),
so there is no cross-origin request and the API needs no CORS setup. If the API
isn't running, the page says it can't reach it.

### A note on ports

Postgres is published on host port **5433**, not the usual 5432, because the
development machine already runs a native PostgreSQL service on 5432. The
container listens on 5432 internally; only the host side moved. Point any GUI
client at `localhost:5433`, database `goodspot`, user `goodspot`.

### Weather (National Weather Service)

The API calls the free, keyless [NWS API](https://www.weather.gov/documentation/services-web-api)
for hourly forecasts. NWS requires a `User-Agent` that identifies the app and
a way to contact you. Set your own before running:

```
# macOS / Linux / Git Bash
export NWS_USER_AGENT="GoodSpot/0.1 (you@example.com)"
# PowerShell
$env:NWS_USER_AGENT = "GoodSpot/0.1 (you@example.com)"
```

When the API runs in Docker (`docker compose up`), set it in `.env` instead
(see `.env.example`); Compose passes it to the container. Without it the
default names the app and this repository. Forecasts are cached
in Postgres (`weather_location`, `weather_hour`) for an hour. If NWS is down
the API still answers, from older cached data or with weather marked
`UNAVAILABLE`.

Try it (court ids 1-4 are the seeded courts; `at` is optional, default now):

```
curl "http://localhost:8080/courts/1/weather"
curl "http://localhost:8080/courts/1/weather?at=2026-12-08T18:00:00-05:00"
```

### Busyness and "best court" (session 4)

```
# One court, with every signal that went into its score
curl "http://localhost:8080/courts/1/busyness?at=2026-12-12T10:00:00-05:00"

# Best courts near a point at a time, quiet-and-close first
curl "http://localhost:8080/courts/best?lat=40.8584&lng=-74.1638&at=2026-12-12T10:00:00-05:00"
```

`at` is ISO-8601 with an offset (URL-encode `+` as `%2B`); omit it for "now".
`/courts/best` also takes `radiusKm` (default 15, max 100) and `limit`
(default 10, max 50). Signal weights, ranking weights and the time zone are in
`application.yml` under `goodspot.signals` and `goodspot.ranking`.

### Errors

Every error response is [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457)
problem-details JSON (`Content-Type: application/problem+json`):

```
curl -i "http://localhost:8080/courts/999/busyness"     # 404, "courtId": 999
curl -i "http://localhost:8080/courts?lat=95&lng=-74"   # 400, "errors": [{"parameter": "lat", ...}]
```

Unknown court is 404. A bad, missing or unparseable parameter is 400 with an
`errors` list naming each parameter. Postgres unreachable is 503. Anything
unexpected is 500 with a generic message (the detail goes to the log). NWS
being down is **not** an error: busyness and ranking still return 200, with
lower confidence. See `ApiExceptionHandler` and `docs/sessions/session-7.md`.

Every datasource value is an environment variable with a local default
(`SPRING_DATASOURCE_URL`, `_USERNAME`, `_PASSWORD`), so the same build runs
against RDS without a code change. Copy `.env.example` to `.env` to change the
local credentials; `.env` is read by Docker Compose and is gitignored.

## Signal fusion design

<!-- Session 18. How each signal is normalized, how weights were chosen, how
     confidence is derived, and how the system degrades when a source is down. -->

## Testing

Two commands, two kinds of test:

```
cd api
./mvnw test     # unit tests only: no Docker, no database, a few seconds
./mvnw verify   # unit tests + integration tests: needs Docker running
```

`verify` does **not** need `docker compose up`. The integration tests start
their own throwaway Postgres 16 in Docker (Testcontainers), run the Flyway
migrations on it, and remove it afterwards. Docker Desktop just has to be
running. The first run downloads the `postgres:16-alpine` image.

**Unit tests** (`*Test`, run by Maven Surefire) cover the parts that hold the
logic:

- Signals, sun times and holidays (`busyness/signal/*Test`).
- The scorer, the score levels and the reading's range checks
  (`BusynessScorerTest`, `BusynessScoreLevelTest`, `BusynessSignalTest`).
  Expected values are worked out by hand in a comment next to each assertion.
- `BusynessService`: a signal that throws becomes "unavailable" and the request
  still scores; signals see the court's local clock.
- The ranker and `BestCourtsService`: quiet-but-farther beats packed-next-door,
  only the weight ratio matters, ties are deterministic, the limit is applied.

**Integration tests** (`*IT`, run by Maven Failsafe during `verify`) run the
whole app against real Postgres. Only the National Weather Service is faked:

- `MigrationIT`: migrations apply to an empty database, the four seed courts
  exist, and the CHECK constraints reject bad rows.
- `CourtRepositoryIT`: the bounding-box + haversine SQL, including exact radius
  edges, high latitude, the antimeridian and tie order.
- `WeatherCacheRepositoryIT`, `WeatherServiceIT`: the weather cache tables,
  upsert-and-replace, and falling back to a stale cached forecast when NWS is down.
- `CourtsApiIT`, `ApiApplicationIT`: the HTTP endpoints end to end (JSON shape,
  404, 400, lower confidence when NWS is down) and the health check.
- `ErrorResponsesIT`: every error response (404, 400, 405, 500) in the
  problem-details format, and NWS failures leaving busyness at 200.

`ApiExceptionHandlerTest` (a unit test) covers the cases an integration test
can't trigger on demand: database unreachable (503) and an unexpected bug (500
without leaking the exception message).

**Web tests** run with Vitest in jsdom (a browser DOM in Node, no real browser
needed):

```
cd web
npm test -- --watch=false
```

- `format.spec.ts`: percent, distance and confidence wording, including the
  floating-point rounding edge (`0.285` → 29%).
- `courts-api.spec.ts`: the HTTP call against Angular's `HttpTestingController`:
  the exact URL and parameters, `at` always sent as UTC with `Z`, and every
  failure (problem details, unreachable, non-JSON) turned into one sentence.
- `best-courts.spec.ts`: the page with hand-written fakes for the API and the
  browser's geolocation: loading, list in rank order, empty, error and
  recovery, chosen time, "use my location", and invalid coordinates never
  reaching the API.

### Continuous integration

Every push to any branch runs [`.github/workflows/ci.yml`](.github/workflows/ci.yml)
on a fresh GitHub-hosted Ubuntu machine:

1. **Build and test**: `./mvnw -B -ntp verify` on JDK 21 (Temurin): unit
   tests, then the Testcontainers integration tests (the runner has Docker).
2. **Web tests and production build**: in parallel with step 1. `npm ci`,
   the Vitest suite, then `ng build` (strict template type-checking and the
   bundle-size budgets).
3. **Image builds and stack serves**: only if step 1 passed. Runs
   `scripts/smoke-test.sh`, the same script you run locally: `docker compose up
   --build --wait`, then checks the running API from outside.
4. **Script tests**: in parallel. The two AWS checkers run against a fake `aws`
   program, so CI needs no AWS account. `rds-bootstrap.test.sh` runs the RDS
   setup SQL on a real throwaway Postgres 16, as a non-superuser like the one
   RDS gives you, then applies the Flyway migrations as the app's role.

No secrets are used. Compose falls back to the throwaway defaults in
`docker-compose.yml`. PRs from forks are tested through the `pull_request`
trigger. PRs from branches in this repo skip it because their push run already
covered the same commit. Results show as a check on each commit and PR, and in
the repo's Actions tab. When a test fails, the Surefire/Failsafe reports can be
downloaded from that run's summary page for 7 days.

To get the same answer locally before pushing:

```
cd api && ./mvnw verify && cd .. && scripts/smoke-test.sh
cd web && npm test -- --watch=false && npm run build
scripts/aws/check-account-baseline.test.sh && scripts/aws/check-rds.test.sh
```

`scripts/aws/rds-bootstrap.test.sh` also needs a throwaway Postgres; the
command to start one is at the top of the file.

## Roadmap

Four-week v1, then a v2 backlog. Both are in [`CLAUDE.md`](CLAUDE.md).

## What I'd do differently

<!-- Session 18. Honest section. No invented metrics anywhere in this file —
     any number here comes from something that was actually measured. -->

## Decisions

Architectural decisions and their tradeoffs: [`docs/DECISIONS.md`](docs/DECISIONS.md).
