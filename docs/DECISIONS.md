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
