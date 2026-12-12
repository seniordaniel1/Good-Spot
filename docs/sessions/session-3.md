# Session 3: NWS weather client

**Status:** built on `agent/v1`, 2026-12-06. Code written; JUnit suite **not run
here** (see Verification).

## What was built

| File | What |
|---|---|
| `db/migration/V3__create_weather_cache.sql` | `weather_location` (one row per place) + `weather_hour` (one row per forecast hour). |
| `weather/NwsClient.java` | The two NWS calls (`/points` → `forecastHourly`), mapped to `HourlyWeather`. Every failure becomes `NwsUnavailableException`. |
| `weather/NwsConfig.java`, `NwsProperties.java` | Dedicated `RestClient` with User-Agent, `Accept: application/geo+json`, 3 s / 5 s timeouts. All values in `application.yml`. |
| `weather/RateLimiter.java` | Spaces NWS calls ≥ 500 ms apart and refuses if a caller would wait over 2 s. |
| `weather/WeatherCacheRepository.java` | Cache reads/writes with `JdbcClient`; refresh is one transaction. |
| `weather/WeatherService.java` | Decides whether to use the cache, call NWS, or fall back. Never throws for an NWS problem. |
| `weather/WeatherReport.java` | Answer + trust level: `FRESH`, `STALE`, `NOT_COVERED`, `UNAVAILABLE`. |
| `TimeConfig.java` | One injectable `Clock`, so "now" can be fixed in tests. |
| `court/CourtController.java` | New `GET /courts/{id}/weather?at=` for checking the client before session 4 uses it. |
| `court/CourtRepository.java` | `findById`; the row mapper is now shared by both queries. |
| 4 test classes + 2 JSON fixtures | See Verification. |

Try it: `curl "http://localhost:8080/courts/1/weather"`. Set `NWS_USER_AGENT`
to include your email first (README → Weather).

## How a request flows

```
WeatherService.forecastAt(lat, lng, T)
  round to 4 dp → look up weather_location
  younger than 1 h?  → yes: read the hour containing T from weather_hour (FRESH)
                     → no, and not in 5-min backoff:
                         grid URL known? reuse it : GET /points/{lat},{lng}
                         GET {forecastHourly} → ~156 hours
                         one transaction: upsert location, delete old hours, insert new
                       NWS failed → remember failure, fall through
  cache ≤ 12 h old → STALE; older or none → UNAVAILABLE
  T not in any cached hour → NOT_COVERED
```

## About the data source (honest version)

- NWS's API is **official, free, keyless and public**. It's US-only, which is fine here.
- It **requires a User-Agent** identifying the app and a contact, and can block
  clients that don't send one. The default in `application.yml` names the app
  and repo; your email in `NWS_USER_AGENT` is better.
- **No SLA, and the rate limit isn't published.** NWS only says it's "generous".
  Our 500 ms / 2 s pacing is our own conservative choice, not an NWS number.
- Wind arrives as **text** ("5 to 15 mph"), not a number. We parse it and take
  the upper end. Anything unreadable becomes `null` (unknown), never `0` (calm).
- A forecast is a forecast. Nothing here measures how accurate it is.

## Decisions (interview framing)

**Cache in Postgres, not memory** (ADR-004). Survives restarts and redeploys.
Session 16 restarts the container on every merge, and a memory cache would
start empty each time and hit NWS hard. You can also inspect it with SQL. The
cost: a schema to maintain, and each lookup is a DB round trip.

**Normalised rows, not JSONB.** Session 4 asks "the hour containing T". That's
`starts_at <= T AND ends_at > T` on an indexed table. In JSONB you'd have to
unpack an array.

**`NUMERIC(7,4)` key, not `DOUBLE PRECISION`.** The key is matched with `=`.
Floats can't be compared reliably with `=`, but exact decimals can. 4 dp is
NWS's own maximum precision.

**Serve stale rather than fail** (the CLAUDE.md "degrade gracefully" rule).
A 3-hour-old forecast for 6 pm is still useful. A 3-day-old one isn't, so past
12 h we say `UNAVAILABLE`. Session 4 turns these statuses into confidence.

**Back off after a failure.** Without it, while NWS is down every request
would wait out a 5 s timeout. With it, each location pays that once per 5
minutes and everything else answers from cache straight away. It's a
poor man's circuit breaker.

**Hand-written rate limiter, not Resilience4j** (ADR-005). It's 40 lines, has
no dependency, and is easy to explain. It **refuses** rather than queueing past
2 s, because a user waiting on our queue is worse than a slightly stale answer.

**Upsert first in the refresh transaction.** `INSERT … ON CONFLICT DO UPDATE`
locks the location row, so two simultaneous refreshes of the same place run
one after the other. This was checked on real Postgres. With the upsert first,
both concurrent refreshes succeeded. Without it, the second failed with
`duplicate key value violates unique constraint "weather_hour_pkey"`.

**Only follow forecast URLs on api.weather.gov.** We fetch a URL that came out
of a response body. Checking the host means a bad or spoofed response can't
make our server request some other address (that's SSRF; see Jargon).

**Assumption I made:** added `GET /courts/{id}/weather` so you can see the
client working before session 4. It returns 200 even when NWS is down. The
status field carries the problem.

## Verification: what actually ran here

This cloud environment **can't reach Maven Central or api.weather.gov** (its
network allowlist blocks them) and has **no Docker daemon**. So
`./mvnw verify`, the JUnit tests and the Spring app **did not run**. What did run:

- `ForecastLocation`, `WindSpeed`, `RateLimiter`, `HourlyWeather` and
  `WeatherReport` compiled with plain `javac`. A harness making the same checks as
  `RateLimiterTest` and `WindSpeedAndLocationTest` passed them all.
- On a real PostgreSQL 16: V1 + V2 + V3 applied cleanly. Upsert returns the same
  id on repeat. The hour lookup picks the right hour, including at the exact
  boundary (14:00 goes to the 14:00–15:00 hour). Each CHECK, the PK and the FK
  rejected bad rows. Deleting a location cascades to its hours. Concurrent
  refreshes behave as described above.
- **Not run:** `NwsClientTest` (MockRestServiceServer) and `WeatherServiceTest`
  (Mockito). They need Spring and Mockito jars. The JSON fixtures were written by
  hand in NWS's documented shape, not captured live.
- **Risk to check on your machine:** this code was written for Spring Boot 4 /
  Jackson 3 and couldn't be compiled against them here. If something doesn't
  compile, the likeliest spots are `NwsConfig` (`JdkClientHttpRequestFactory`)
  and the `@JsonIgnoreProperties` import in `NwsResponses`.

**On your machine:** `docker compose up -d`, then `cd api && ./mvnw verify`,
then run the app and `curl "http://localhost:8080/courts/1/weather"`. Then
check `SELECT * FROM weather_location;` in your DB client.

## Jargon

- **TTL (time to live):** how long a cached value counts as fresh.
- **Stale-while-error / serve stale:** answering from expired cache when the source fails.
- **Backoff:** waiting before retrying something that just failed.
- **Circuit breaker:** stops calling a failing dependency for a while so failures are fast. Our backoff is a minimal one.
- **Rate limiter:** caps how often we call something.
- **Upsert:** insert, or update if the row already exists (`INSERT … ON CONFLICT DO UPDATE`).
- **Row lock:** Postgres holds a lock on a row being changed until the transaction ends. Other writers to that row wait.
- **`TIMESTAMPTZ`:** Postgres timestamp stored as an absolute instant (UTC internally). Shown in the session's time zone.
- **`NUMERIC`:** exact decimal type. Slower than `DOUBLE PRECISION` but compares exactly.
- **SSRF (server-side request forgery):** tricking a server into making requests to a URL the attacker chose.
- **MockRestServiceServer:** Spring test tool that swaps out the real HTTP transport so client code runs against scripted responses.
- **Mockito mock:** a stand-in object whose responses the test scripts. Used here for unit logic only, never in place of real Postgres in integration tests.
- **GeoJSON (`application/geo+json`):** JSON format for geographic features. NWS's native response type.

## Quiz

<details>
<summary>1. NWS goes down for an hour at 5 pm. What does a user asking about 6 pm see, and why doesn't the request take 5 seconds?</summary>

They get a normal 200. If the cache was refreshed within the last 12 hours,
the 6 pm hour comes back as `STALE`. Otherwise it's `UNAVAILABLE`. Only the
first request per location in each 5-minute window tries NWS and waits for the
timeout. The backoff makes the rest skip NWS and answer from cache at once.
</details>

<details>
<summary>2. Why store lat/lng as NUMERIC(7,4) in weather_location when court uses DOUBLE PRECISION?</summary>

In `weather_location` the pair is an identity, matched with `=` and a UNIQUE
constraint. Floating-point equality is unreliable, and exact decimals don't have
that problem. Four places is the precision NWS accepts. In `court` the values
feed trig functions and range comparisons, which is what floats are for.
</details>

<details>
<summary>3. Two requests refresh the same location at the same moment. What stops a primary-key error?</summary>

The refresh transaction does the upsert first. That locks the
`weather_location` row, so the second transaction waits at its upsert until the
first commits. Then it deletes the first one's hours and inserts its own. We
tested the opposite ordering on Postgres and it failed with a duplicate key.
</details>
