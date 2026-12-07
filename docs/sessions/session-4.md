# Session 4: Signals, scoring with confidence, and ranked "best courts"

**Status:** built on `agent/v1`, 2026-12-07. Code and signal tests written; the
JUnit suite **was not run here** (see Verification).

## What was built

| File | What |
|---|---|
| `busyness/signal/BusynessSignal.java` | The shared reading: `value` (-1..+1), `weight`, `confidence` (0..1), `detail`. |
| `busyness/signal/Signal.java` | The interface every signal implements. `name()`, `weight()`, `evaluate(SignalContext)`. |
| `busyness/signal/SignalContext.java` | What a signal is given: the court, the instant, and the same instant on the court's local clock. |
| `busyness/signal/DayTimeSignal.java` | Baseline weekly rhythm: two 24-hour curves (weekday, weekend), interpolated by the minute. |
| `busyness/signal/WeatherSignal.java` | Wind, rain chance and temperature from the session 3 cache. Forecast freshness becomes confidence. |
| `busyness/signal/SunCalculator.java` | Sunrise/sunset computed locally (no API). |
| `busyness/signal/DaylightSignal.java` | Darkness ramp around sunrise/sunset, scaled by whether the court is lit. |
| `busyness/signal/HolidayCalendar.java`, `HolidaySignal.java` | US holidays as rules ("4th Thursday of November"), including observed days. |
| `busyness/signal/SignalProperties.java`, `SignalConfig.java` | `goodspot.signals.*`: time zone and the four weights. |
| `busyness/BusynessScorer.java` | Pure arithmetic: readings → score + confidence. Knows no signal by name. |
| `busyness/BusynessService.java` | Runs every `Signal` bean, isolates failures, calls the scorer. |
| `busyness/BusynessController.java`, `BusynessResponse.java` | `GET /courts/{id}/busyness?at=` |
| `ranking/CourtRanker.java` | Pure arithmetic: blends quietness and closeness into a rank score. |
| `ranking/BestCourtsService.java`, `BestCourtsController.java`, `BestCourtResponse.java`, `RankingProperties.java` | `GET /courts/best?lat=&lng=&at=&radiusKm=&limit=` |
| 7 test classes | Signals, sun times and holidays. **Scorer and ranker tests are session 5.** |

Try it (Postgres up, app running):

```
curl "http://localhost:8080/courts/1/busyness?at=2026-12-12T10:00:00-05:00"
curl "http://localhost:8080/courts/best?lat=40.8584&lng=-74.1638"
```

## The model in one paragraph

Start at 0.5 ("no idea"). Each signal pushes the score up or down by at most
its weight, scaled by how sure it is this time:

```
score      = clamp(0.5 + Σ value × weight × confidence, 0, 1)
confidence = Σ weight × confidence  /  Σ weight
```

Confidence means "the share of the evidence we expected that we actually got."
It does **not** mean "probability the score is right". Nothing in v1 has been
compared with real court occupancy. That comparison is v2's field validation.

Ranking then blends quiet and close, both scaled 0..1:

```
rankScore = (0.7 × (1 − busyness) + 0.3 × (1 − distanceKm / radiusKm)) / (0.7 + 0.3)
```

## What a response looks like

These are real outputs from running the scoring code here, for Veterans
Memorial Park with a mocked "nice weather" forecast (5 mph, 10% rain, 65F):

| When | Score | Confidence | Why |
|---|---|---|---|
| Sat 10:00 | 0.94 BUSY | 1.00 | Weekend peak (+0.35), nice weather (+0.09) |
| Mon 18:00 (Dec) | 0.72 BUSY | 0.85 | Weekday evening (+0.25), dark but lighting unknown (−0.12) |
| Tue 03:00 | 0.12 QUIET | 0.85 | Night (−0.35), dark (−0.12) |
| Christmas 11:00 | 0.54 MODERATE | 1.00 | Family holiday (−0.13) |
| Sat 10:00, NWS down | 0.85 BUSY | 0.77 | Weather drops out; confidence falls by its 0.30/1.30 share |

These numbers are the model doing what it was told. They are **not**
predictions anyone has checked against a real court.

## The thing to notice: every seeded court has unknown lighting

OpenStreetMap doesn't record lighting for any of the four courts, so `lit` is
NULL for all of them. After dark the daylight signal therefore says "probably
quieter, not sure" (−0.6 at confidence 0.5, so a −0.12 push) instead of "empty".
That's why Monday 6 pm in December still scores BUSY.

That is the honest output for the data we have. **The highest-value fix is
data, not code:** find out whether each park has lights (from the town's parks
page, or by driving past), then add a migration setting `lit`. That is
verifying public facts, not user data, so it fits v1's scope. Your call.

## Decisions (interview framing)

**Additive "push from neutral", not a weighted average** (ADR-006). With a
weighted average, every signal has to say "how busy" in absolute terms. A
neutral signal (no holiday) still pulls the result toward whatever number it
picks. In the additive form, "no effect" is just 0, and a missing signal
(confidence 0) pushes nowhere, so the system degrades gracefully. A
multiplicative model ("baseline × weather factor × light factor") was the
other candidate. It handles "dark means empty" more naturally, but the
baseline signal has to be special, so you can no longer add or remove signals
without touching the scorer. The additive form is also a linear model, which
means v2 can *fit* the weights (logistic regression) instead of hand-picking them.

**Weight vs confidence are different things.** Weight is "how much do I trust
this *kind* of evidence" (config, fixed). Confidence is "how much do I trust
*this reading*" (per request: a stale forecast, unknown lighting). Keeping them
separate is what lets an NWS outage lower confidence without changing the model.

**Signals as Spring beans injected as `List<Signal>`.** The service never names
a signal. Adding one = one new `@Component` plus a weight in YAML. This is the
seam CLAUDE.md asks for: in v2, Kafka replaces the method call.

**A throwing signal becomes "unavailable", not a 500.** `BusynessService` wraps
each `evaluate()` call, logs at ERROR (it's a bug, not an expected outage), and
scores from the rest. Expected failures such as NWS being down are handled
*inside* the weather signal, so they never get that far.

**Sun times computed locally, holidays as rules** (ADR-008). No new API or
dependency. Sunrise/sunset is arithmetic; checking it against an independent
library showed agreement within about 2 minutes (see Verification). The
holiday rules don't go stale the way a list of dates would. The sorting into
"day off / partial / family" is a judgement about behaviour, and the doc
comment says so.

**Ranking weights 0.7 busyness / 0.3 distance, in config** (ADR-007, yours to
own). Distance is scaled by the *search radius*, not by the farthest court
found. That keeps a court's score from changing when some other court enters
or leaves the result set. Confidence is not part of the rank score, because it
already shrank each unsure signal's push. Counting it again would favour
well-documented courts over quiet ones.

**One time zone in config (`America/New_York`), not per court.** Every court is
in NJ. A per-court zone column is the fix when courts span zones. Day-of-week
and holidays are read on the local clock: 03:00 UTC on Dec 26 is still
Christmas evening in NJ, and a test pins that.

**Assumptions I made (say if you disagree):**
- Holiday list = the 11 federal holidays + the day after Thanksgiving.
- `/courts/best` defaults: radius 15 km, 10 results.
- `level` thresholds (QUIET < 0.35 ≤ MODERATE < 0.65 ≤ BUSY) are display only.
- The session 3 `/courts/{id}/weather` endpoint stays as a debugging aid.

## Verification: what actually ran here

Same environment limits as session 3: **Maven Central is blocked** (so no
Spring, JUnit, AssertJ or Mockito jars) and **there is no Docker daemon**. So
`./mvnw verify` and the new JUnit classes **did not run**. What did run:

- Every new production class except the two controllers and
  `BestCourtsService` compiled with plain `javac` against small stand-ins for
  the Spring annotations, SLF4J and `WeatherService`.
- A harness making the same checks as the 7 new test classes (curves, twilight ramp, lit/unlit/unknown, weather thresholds and freshness,
  holiday dates and kinds, local-date handling, polar cases) passed with 0 failures.
- **Sun times:** compared with the Python `astral` library (an independent
  implementation) for 2026, every 7th day, at New Jersey, London, Sydney and
  Los Angeles. Max difference 128 s. (Reykjavik's summer weeks differ only
  because the two libraries pick different days when sunset falls after midnight.)
- **Holidays:** compared with the Python `holidays` package for 2024–2030,
  observed dates included. Identical, except the day after Thanksgiving,
  which we add on purpose.
- The score table above came from running `BusynessService` + all four
  signals + `CourtRanker` end to end with a fake weather source.
- **Not run:** the controllers, Spring wiring and config binding (e.g.
  `ZoneId` from YAML), and the JUnit/Mockito tests themselves.

**On your machine:** `docker compose up -d`, `cd api && ./mvnw verify`, run the
app, then the two curls above. If something fails to bind at startup, look at
`goodspot.signals` / `goodspot.ranking` in `application.yml` first.

## Jargon

- **Signal ensemble:** several weak predictors combined into one prediction.
- **Prior:** what you assume before seeing evidence. Here, the hand-written weekday/weekend curves.
- **Linear interpolation:** drawing a straight line between two known points to estimate the value between them.
- **Clamp:** force a number into a range (here 0..1).
- **Additive model:** the effects add up. **Multiplicative:** they multiply, so one zero wipes out everything.
- **Logistic regression:** a standard way to learn weights for an additive model from labelled data. It's the v2 path once there are field observations.
- **Calibration:** whether "0.8 confident" is actually right 80% of the time. v1 is uncalibrated, and the docs say so.
- **Solar transit / declination / hour angle:** when the sun is highest; how far north or south of the equator it is; how far either side of transit it crosses the horizon.
- **Observed holiday:** the weekday off when the real date falls on a weekend.
- **Sealed interface:** a Java interface that lists every class allowed to implement it, so a `switch` over them can be checked as complete by the compiler.

## Quiz

<details>
<summary>1. NWS is down. Walk through what <code>/courts/best</code> returns and why it's still 200.</summary>

`WeatherService` returns `UNAVAILABLE` (or `STALE` if a forecast under 12 h
old is cached) instead of throwing. `WeatherSignal` turns `UNAVAILABLE` into a
reading with confidence 0. It contributes nothing to the score, but its weight
stays in the confidence denominator. So the score comes from day/time,
daylight and holiday, and confidence drops by 0.30 / 1.30 ≈ 23%. Ranking runs
as usual. Nothing threw, so it's a 200.
</details>

<details>
<summary>2. Why not average the signals' busyness estimates?</summary>

A weighted average makes every signal answer "how busy, 0 to 1" on its own.
Then "not a holiday" has to pick a number, and that number drags every
ordinary day toward it. In the additive model, "no effect" is 0 and "missing"
is confidence 0. Both leave the score alone, so adding or losing a signal
doesn't shift everything else. The tradeoff: a hard veto ("dark and unlit
means empty") isn't automatic. It only happens if the daylight weight is large
enough.
</details>

<details>
<summary>3. You add a "school calendar" signal in v2. What changes?</summary>

A new `@Component` implementing `Signal`, plus its weight in
`application.yml`. `BusynessScorer`, `BusynessService` and the ranking don't
change. The service picks it up from the injected `List<Signal>`. (Adding the
data source itself is on the "ask me first" list.)
</details>
