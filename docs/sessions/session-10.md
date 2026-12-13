# Session 10: Minimal Angular page, ranked courts with busyness and confidence

**Status:** built on `agent/v1`, 2026-12-13. **Week 2 gate.** As planned for
gate sessions, there's no bug hunt, just the quiz at the bottom.

| What | Result |
|---|---|
| Web tests (Vitest, jsdom), in this environment | 25 run, 25 passed |
| Same, in CI (run 49111379224, commit `3251c09`) | 25 passed; `ng build` OK; job took 17 s |
| API `./mvnw verify` in CI, same run | passed (unchanged code; Maven Central is still blocked here, so it only runs on GitHub) |
| Smoke test in CI, same run | passed |
| Page against the real API | **not done**: the API can't be built in this environment. Checked instead against a stand-in server on :8080 that returned the `BestCourtResponse` shape. The proxy forwarded both requests, and 6 pm local went out as `at=…T23:00:00.000Z`. No console errors. Please try it against the real API (below). |

## What was built

```
browser ─▶ localhost:4200 (ng serve)
             ├─ /            → the Angular app
             └─ /courts/...  → proxied to localhost:8080 (the API)

BestCourts (page component)
   form: lat, lng, when ─┐
   "Use my location" ─▶ Geolocator ─┤
                                    ▼
                     searches (Subject) ─ switchMap ─▶ CourtsApi.best()
                                    │                   GET /courts/best
                                    ▼
                results: loading | loaded(courts) | failed(message)  (a signal)
```

| File | What it does |
|---|---|
| `web/` | New Angular 22 app (standalone components, zoneless, strict TypeScript + `strictTemplates`). |
| `src/app/courts/best-court.ts` | `BestCourt`: the TypeScript shape of one `GET /courts/best` entry, copied from `BestCourtResponse`. |
| `src/app/courts/courts-api.ts` | The only HTTP code. Builds the query, sends `at` as UTC, and turns every failure into one readable sentence. |
| `src/app/courts/geolocator.ts` | Browser geolocation wrapped as an Observable, so tests can fake it. |
| `src/app/courts/format.ts` | Pure helpers: percent, distance, "High/Medium/Low confidence", level words. |
| `src/app/best-courts/*` | The page: search form, loading/empty/error states, ranked list with a busyness meter and confidence. |
| `web/proxy.conf.json` | Dev-server rule: `/courts` → `http://localhost:8080`. |
| `.github/workflows/ci.yml` | New `web` job, parallel with `test`: `npm ci` → tests → production build. |
| `README.md` | How to run the web app; web tests; CI now has three jobs. |

### Two bugs the tests caught while building

1. **`0.285` showed as 28%, not 29%.** `0.285 * 100` is
   `28.499999999999996` in binary floating point, so `Math.round` went down.
   The API sends three-decimal values, so this would happen with real data.
   Fix: round to whole thousandths first (`285`), then to a percent (`28.5` →
   `29`). A test pins it.
2. **A test that couldn't fail.** I broke the code on purpose to check the
   component tests. Removing the "is the form valid?" guard in `search()`
   didn't fail anything: the only test clicked a *disabled* button, which
   never calls `search()`. Added a test that submits the form directly. It
   now fails when the guard is removed. (Removing the inner `catchError` did
   fail two tests, as it should.)

## Decisions (interview framing)

**1. The browser talks only to its own origin: dev proxy, no CORS (ADR-014).**
Options: enable CORS on the API for `localhost:4200`, or make every request
same-origin. I picked same-origin: `ng serve` forwards `/courts` to the API,
and the app uses relative URLs. No CORS code exists, so there's no CORS code
to misconfigure. The cost: the proxy only exists in development. In session
14, CloudFront must route `/courts*` to EC2 (still same-origin), or we add
CORS then. That's an open choice for session 14, not decided here.

**2. `at` is always sent as UTC with a `Z`.**
`<input type="datetime-local">` gives `2026-12-14T18:00`, with no offset,
meaning 6 pm on the browser's clock. `new Date(value).toISOString()` turns
that into `2026-12-14T23:00:00.000Z`. Why not send `18:00-05:00`? A `+` offset
(Europe) would break: Angular's URL encoder leaves `+` raw, and Spring decodes
`+` in a query string as a space. Using `Z` avoids the problem completely. A
test asserts there's no `+` in the URL.

**3. RxJS for the request flow, signals for the template (ADR-015).**
Each search goes into a `Subject`. `switchMap` starts the request and
**cancels the previous one** if it's still in flight, so a slow answer to an
old search can't overwrite the new one. `catchError` sits *inside* the
`switchMap`: a failed request becomes a `failed` state, and the stream keeps
working for the next search. If it were outside, the first error would end
the stream and the page would stop searching. A test checks this.
`toSignal` turns the stream into a signal the template reads. The result is
one of exactly three states (loading / loaded / failed), so the page can't
show a spinner and an error at once.

**4. The page displays the API's ranking and doesn't recompute it.**
Ranking weights live in `application.yml`. If the page also sorted, there
would be two rankings that could disagree.

**5. Hand-written fakes and Vitest in jsdom (ADR-015).**
Same rule as the API (ADR-009). `FakeCourtsApi` records each query and
answers through a `Subject` the test controls, so "still loading" can be
asserted before "answered". `HttpTestingController` (Angular's fake HTTP
backend) tests `CourtsApi` against exact URLs and real error bodies. Vitest
in jsdom is what Angular 22 generates. Karma is deprecated. Cost: jsdom isn't
a real browser, so layout, the native date picker and real geolocation
aren't tested. An end-to-end Playwright test is the upgrade, but it's not in
the v1 plan.

**6. Confidence shown as words plus a number.**
"High / Medium / Low confidence" at 0.75 and 0.5. These thresholds are
presentation choices, not calibrated probabilities. v1 can't calibrate
anything without field data (v2). The footer says busyness is a relative
forecast, not a head count, and that it hasn't been checked against real
visits. That's the honest framing CLAUDE.md asks for.

**7. "Use my location" stays inside the no-user-data rule.**
The browser's position is used as the search point for one request. It isn't
stored or sent anywhere else, so it's a query parameter, not user data.
Browsers only allow geolocation on `https://` or `localhost`, and
CloudFront serves https.

**Not done, on purpose:**
- **A `web` container in `docker compose`.** The definition of done says
  "runs locally with one command". Right now the web app needs `npm start`
  as well. Serving it from Compose means a new container (for example nginx
  serving the build and proxying `/courts`). That's a new service, so it's on
  your "ask me before" list. See "For Daniel".
- **Router, NgRx, a UI component library, the per-court hourly strip.**
  One page doesn't need them. The hourly strip was "if time allows", and it
  would need N requests or a new endpoint.
- **CI path filters.** The new web job takes 17 s, so skipping work isn't worth
  the YAML yet.

## For Daniel

- **Try it (5 minutes):** `docker compose up --build`, then in another
  terminal `cd web && npm ci && npm start`, and open http://localhost:4200.
  You should see the four seeded courts ranked. Stop the API and press
  "Find courts" to see the error state.
- **Decision needed:** should `docker compose up` also serve the web app (one
  more container, nginx, local only; production stays S3 + CloudFront)? It
  would make "one command from a clean clone" literally true. I didn't add it
  because a new service needs your OK. Reply yes/no.
- Node 22 LTS or newer is now needed for the web app (README updated).

## Jargon

- **Origin:** scheme + host + port. `http://localhost:4200` and `http://localhost:8080` are different origins.
- **CORS (Cross-Origin Resource Sharing):** response headers a server sends to let pages from *other* origins read its responses. Browsers enforce it; curl ignores it.
- **Preflight:** the `OPTIONS` request a browser sends before some cross-origin requests to ask permission.
- **Dev-server proxy:** `ng serve` forwards matching paths to another server, so the browser sees one origin.
- **Standalone component:** an Angular component that lists its own imports, with no `NgModule`.
- **Zoneless:** Angular updates the screen when signals change or events fire, instead of patching every async API with zone.js.
- **Signal:** a value Angular tracks. When it changes, the parts of the template that read it re-render.
- **`toSignal`:** turns an Observable into a signal, subscribing for the component's lifetime.
- **`switchMap`:** for each new value, unsubscribe from the previous inner Observable (cancelling its HTTP request) and switch to the new one.
- **Discriminated union:** a TypeScript type like `{kind:'loading'} | {kind:'failed', message}`. Checking `kind` tells the compiler which fields exist.
- **jsdom:** a browser DOM implemented in JavaScript, so component tests run in Node without a browser.
- **Vitest:** the test runner (like JUnit + Surefire for TypeScript). Angular 22's default.
- **`HttpTestingController`:** Angular's fake HTTP backend for tests. You assert on the request, then `flush` a response.
- **`npm ci`:** installs exactly what `package-lock.json` pins and fails if it disagrees with `package.json`. The CI counterpart of `npm install`.
- **Bundle budget:** a size limit in `angular.json`; the production build warns or fails past it.
- **Mutation check:** deliberately breaking the code to confirm a test fails. A test that survives the break isn't testing that code.

## Week 2 gate quiz

<details>
<summary>1. A user picks 6 pm, then immediately changes the location and searches again. The first request is slow. Walk through what the page shows, and what would go wrong with <code>mergeMap</code> instead of <code>switchMap</code>.</summary>

With `switchMap`, the second search unsubscribes from the first request, and
Angular's HttpClient aborts it. The page goes loading → second result, and the
first answer never arrives. With `mergeMap`, both requests run and whichever
finishes *last* wins. If the slow first one lands after the second, the page
shows results for the old location under the new inputs. That's a race
condition, and the user can't see it. `concatMap` would queue the second
search behind the slow one, which is correct but slow.
</details>

<details>
<summary>2. Why do the integration tests (session 6) use Testcontainers against real Postgres, when the web tests here use fakes? Isn't that inconsistent?</summary>

Fake whatever isn't the thing under test. The API's integration tests exist
to check SQL, migrations and constraints: the haversine query, CHECK
constraints, upserts. Only real Postgres can answer whether those are
correct (an H2 or mock would accept SQL that Postgres rejects, or the
reverse). The page tests check the page: rendering, states, what it asks
for. The API's correctness is already tested elsewhere. NWS is faked on the
API side for the same reason.
</details>

<details>
<summary>3. NWS is down and a user loads the page. Trace what happens from the browser to the database and back. What does the user see?</summary>

Browser → `/courts/best` → (proxy) → API → bounding-box + haversine query in
Postgres → for each court, `BusynessService` asks each signal. The weather
signal finds NWS failing: it serves a cached forecast if one is fresh or
within 12 h stale (with lower confidence), otherwise it reports
"unavailable". The scorer still produces a score from day/time, daylight and
holidays, with **lower confidence**, and the response is 200 (session 7). The
page shows the same ranked list, but confidence reads Medium/Low instead of
High. It isn't an error page. That's "degrade gracefully" from end to end.
</details>

<details>
<summary>4. Your multi-stage Dockerfile (session 8): name two things the final image does NOT contain, and why each matters.</summary>

Maven, the JDK and the source code. Those stay in the build stage. The
runtime stage has only a JRE and the layered jar. Smaller image means faster
pulls to EC2 and less to patch. No compiler or build tool means less for an
attacker to use if the container is compromised. It also runs as a
**non-root** user, so a code-execution bug doesn't run as root inside the
container.
</details>

<details>
<summary>5. CI is green but a teammate merges a PR whose checks were red. How was that possible, and what's the fix?</summary>

CI reports results; it doesn't block anything on its own. Blocking needs a
branch ruleset on `main` with "Require status checks to pass" listing the
jobs. That's a repository setting, not YAML, which is why it was left to you
in session 9. Now that there are three jobs, add "Web tests and production
build" to that list as well.
</details>
