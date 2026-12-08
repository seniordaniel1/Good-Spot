# Session 5: Unit tests for scoring and ranking (week 1 gate)

**Status:** built on `agent/v1`, 2026-12-08. Tests written; the real JUnit run
**did not happen here** (Maven Central blocked, no Docker daemon). A stand-in
harness ran the same test files: 50 of 50 passed. See Verification.

## What was built

| File | Tests | What it pins down |
|---|---|---|
| `busyness/BusynessScorerTest.java` | 12 | The formula with worked numbers: neutral start, push = value × weight × confidence, pushes add, clamping at 0 and 1, an unavailable signal costing exactly its share of confidence, order not mattering, no NaN when all weights are 0. |
| `busyness/BusynessScoreLevelTest.java` | 4 | QUIET / MODERATE / BUSY boundaries (inclusive at the bottom), and that "we know nothing" (0.5) reads as MODERATE. |
| `busyness/signal/BusynessSignalTest.java` | 7 | `contribution()`, `unavailable()`, and the range checks that keep bad values (including NaN) out of the scorer. |
| `busyness/BusynessServiceTest.java` | 5 | A signal that throws becomes "unavailable" and the request still scores; all signals throwing still gives 0.5 at confidence 0; readings sorted by name; signals see NJ local time (03:00 UTC Dec 26 is Christmas evening). |
| `ranking/CourtRankerTest.java` | 17 | Quiet-but-farther beats packed-next-door; the formula; only the weight ratio matters; distance-only and busyness-only extremes; edge-of-radius and just-outside-radius; a court's score doesn't change when other courts are added; confidence doesn't affect rank; deterministic tie-breaks; argument checks. |
| `ranking/BestCourtsServiceTest.java` | 5 | The glue: searches with the given radius, scores every court at the requested time, ranks, applies the limit, uses the configured weights, and scores nothing when no courts are in range. |

No production code changed. The tests found no bugs in session 4's code.

## How the tests are built (interview framing)

**Expected values are computed by hand, with the arithmetic in a comment.**
For example: `// 0.7 * 0.8 + 0.3 * (1 - 8/15) = 0.56 + 0.14 = 0.70`. The other
option is a "snapshot": run the code and paste whatever it returns into the
assertion. That's faster, but it locks in whatever bug is there. Hand-worked
numbers check the code against the *model*, and they double as documentation
of the model.

**One test per behaviour, named as a sentence.** For example,
`losingASignalChangesConfidenceNotTheOthersPush` is the "degrades
gracefully" requirement from CLAUDE.md as one test. When it fails, the name
tells you which promise broke.

**Fakes for `Signal`, Mockito only for `BestCourtsService`.** `Signal` is a
three-method interface, so a fake (`FakeSignal.fixed(...)`,
`FakeSignal.throwing(...)`) is shorter than a mock setup and reads like what
it stands for. `CourtRepository` and `BusynessService` are concrete classes
that need a database and other beans, so `BestCourtsServiceTest` mocks them.
That test only checks the wiring; the arithmetic is already covered by
`CourtRankerTest`. The risk with mocks is that they drift from the real
behaviour. Session 6's Testcontainers tests against real Postgres are the
guard against that. (Draft: ADR-009.)

**Tests check pure functions directly.** `BusynessScorer` and `CourtRanker`
have no Spring, no I/O and no clock. That's why 40 of these 50 tests need no
test doubles at all. This is the payoff of the session 4 design: logic in
pure functions, thin services around them.

**Floating-point comparisons use a tolerance.** `isCloseTo(0.70, within(1e-9))`,
not `isEqualTo(0.70)`, because `0.5 + 0.35 - 0.15` isn't exactly `0.7` in
binary floating point. Exact `isEqualTo` is used only where the code returns
an exact constant (0.5, or a clamped 0 or 1).

## Verification: what actually ran here

The same environment limits as sessions 3 and 4: **Maven Central is blocked**
(no Spring, JUnit, AssertJ or Mockito jars) and **there is no Docker daemon**.
So `./mvnw verify` **did not run**, and these tests have **not** run under real
JUnit. What did run:

- **The real test files, unchanged,** compiled with `javac` together with the
  real production classes and small stand-ins for the parts of JUnit, AssertJ,
  Mockito, SLF4J and the Spring annotations they use. A small runner called
  every `@Test` method. Result: **50 tests, 50 passed, 0 failed.**
- `BestCourtsServiceTest` ran against stand-in `CourtRepository` and
  `BusynessService` classes with the same method signatures, because the
  Mockito stand-in can't mock real classes.
- **Mutation check** (the "watch it fail" step from the TDD skill, done after
  the fact because the code already existed): 15 separate one-line bugs were
  put into the production code, one at a time. **Every one was caught** by at
  least one test. Examples: push ignoring confidence (2 tests failed), no
  clamp (2), BUSY boundary exclusive (1), signals read in UTC instead of NJ
  time (1), tie-break order reversed (1), limit ignored (1), ranking weights
  swapped (3).
- **Not run:** real JUnit 5 / AssertJ / Mockito, `ApiApplicationTests` (needs
  Postgres), and the existing signal and weather tests under real JUnit.

**On your machine:** `docker compose up -d`, then `cd api && ./mvnw verify`.
If one of the new tests fails there and not here, the most likely cause is a
difference between my stand-ins and the real libraries. Read the assertion
message first.

## Jargon

- **Unit test:** tests one piece of code with its dependencies replaced or absent. Fast, no database or network.
- **Test double:** anything that stands in for a real dependency in a test. Fakes, stubs and mocks are all test doubles.
- **Fake:** a small working implementation written for tests (here `FakeSignal`).
- **Mock:** a generated stand-in (Mockito) that returns what you program and records how it was called, so you can `verify` it.
- **Mutation testing:** deliberately break the code and check that a test fails. A test that still passes against broken code isn't testing anything. (PIT is the Java tool that automates this; here it was done by hand.)
- **Snapshot test:** asserting whatever the code currently outputs. Catches changes, not bugs.
- **Floating-point tolerance:** comparing decimals as "within 1e-9" because binary doubles can't represent most decimals exactly.
- **Deterministic:** same input, same output, every run. This is why ranking has tie-breaks.

## Week 1 gate quiz

Week 1 built the skeleton, the court search, the NWS client, the signals and
scoring, and these tests. Try to answer before opening.

<details>
<summary>1. Why does <code>/courts</code> use a bounding box before haversine, and why no PostGIS?</summary>

Haversine is a trig formula, so a `WHERE haversine(...) < r` can't use an
index; Postgres would compute it for every row. The bounding box is plain
`BETWEEN` range checks on `lat`/`lng`, which a B-tree index can serve. So the
box cheaply throws most rows away, and haversine runs only on the few left
(the box's corners are outside the circle, so haversine is still needed for
the exact cut). PostGIS would do this with a spatial index. At a handful of
courts it adds an extension and a new concept for no measurable gain, and
CLAUDE.md wants a query you can explain line by line.
</details>

<details>
<summary>2. NWS is down and nothing is cached. Trace a request to <code>/courts/best</code>. What status and what changes in the body?</summary>

`WeatherService` hits its failure path (timeout or 5xx, then backoff) and
returns `UNAVAILABLE` instead of throwing. `WeatherSignal` turns that into
`BusynessSignal.unavailable("weather", 0.30, ...)`, with confidence 0. The
scorer adds 0 push for it, but its 0.30 weight stays in the confidence
denominator, so confidence drops by 0.30/1.30 ≈ 23% and the score comes from
the other three signals. Ranking is unchanged. The response is **200**, with
lower `confidence` values. The test that pins this down is
`losingASignalChangesConfidenceNotTheOthersPush`.
</details>

<details>
<summary>3. Why mock <code>CourtRepository</code> in <code>BestCourtsServiceTest</code> but not in session 6? Isn't that inconsistent?</summary>

They answer different questions. The unit test asks "does the service wire
search, scoring, ranking and the limit together correctly?" A mock makes that
fast and isolates the glue. Session 6 asks "does the SQL actually work
against Postgres?", and only a real Postgres can answer that. A mock would
happily return whatever you tell it, even for a query with a syntax error.
CLAUDE.md requires real Postgres for that layer for exactly this reason.
</details>

<details>
<summary>4. Weights are 0.7 busyness / 0.3 distance. A user searches a 50 km radius instead of 15 km. Can two courts swap order? Why?</summary>

Yes. Closeness is `1 − distance/radius`. A bigger radius shrinks the gap in
closeness between a 2 km and an 8 km court (0.40 apart at 15 km, 0.12 at
50 km). Busyness then dominates more, so a quiet farther court can overtake a
nearer one it lost to at 15 km. That's a consequence of scaling by radius
(ADR-007). The upside: a court's score never depends on which *other* courts
were found (`aCourtsScoreDoesNotDependOnWhichOtherCourtsWereFound`).
</details>

<details>
<summary>5. What is the difference between a signal's weight and its confidence? Give an example where only confidence changes.</summary>

Weight is how much this *kind* of evidence is trusted in general. It's fixed
config, and it caps how far the signal can move the score. Confidence is how
much *this particular reading* is trusted, and it's computed per request.
Example: the daylight signal at 6 pm in December for a court with unknown
lighting. The weight is still 0.40, but confidence is 0.5 because we don't
know whether the court is lit. It pushes −0.6 × 0.40 × 0.5 = −0.12 instead of
−0.24. A stale forecast is another case: weight 0.30, confidence 0.6.
</details>

(Bug hunt skipped for week-gate sessions, per the agent-build instructions.)

## Next

Session 6: Testcontainers integration tests against real Postgres
(`CourtRepository.findNear`, the weather cache, Flyway migrations). That needs
the Testcontainers dependency added to `pom.xml`. It's planned in CLAUDE.md,
so it's not a new major dependency. It also needs Docker to run, so in this
environment those tests will be written but not run.
