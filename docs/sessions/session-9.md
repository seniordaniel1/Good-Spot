# Session 9: GitHub Actions, build and test on every push

**Status:** built on `agent/v1`, 2026-12-12. **CI is green, and this time the
tests really ran.** Maven Central is still blocked in the agent's
environment, but GitHub's runners are not. So for the first time sessions 2–8
were compiled and tested for real, on GitHub:

| What | Result (run 48975943889, commit `b870780`) |
|---|---|
| Unit tests (Surefire, `*Test`) | 155 run, 0 failures, 0 errors, 0 skipped |
| Integration tests (Failsafe, `*IT`, Testcontainers Postgres) | 49 run, 0 failures, 0 errors, 0 skipped |
| `docker compose up --build --wait` | image built, both containers healthy |
| Smoke checks (`scripts/smoke-test.sh`) | 7 of 7 passed |

The first run (commit `d447da6`) also passed every Maven test, but the smoke
job failed. That failure is the most useful thing in this session; see
"The bug CI found on its first run".

## What was built

| File | What it does |
|---|---|
| `.github/workflows/ci.yml` | The pipeline. Two jobs: **test** (`./mvnw -B -ntp verify`) then **container** (`scripts/smoke-test.sh`), on every push to any branch and on PRs from forks. |
| `scripts/smoke-test.sh` | Health check fixed: it now checks HTTP status codes instead of matching JSON text. |
| `README.md` | CI badge, plus a "Continuous integration" section: what runs, when, and how to get the same answer locally. |

### What happens on a push

```
git push ─▶ GitHub sees .github/workflows/ci.yml
             │
             ├─ job "test" (fresh Ubuntu VM)
             │    checkout → JDK 21 + restore ~/.m2 cache → ./mvnw verify
             │    (unit tests → jar → Testcontainers starts Postgres → ITs)
             │        │ passes
             │        ▼
             └─ job "container" (another fresh VM)
                  checkout → scripts/smoke-test.sh
                  (docker compose up --build --wait → 7 HTTP checks)
                  → docker compose down -v (always)
```

A failed step stops its job, the job's red X goes on the commit and on PR #1,
and `container` doesn't start if `test` failed.

## The bug CI found on its first run

The smoke test's health check was:

```bash
[[ "$health" == *'"db":{"status":"UP"'* ]]
```

It was written in session 8 without a running app to try it on. The real
response from the container in CI was:

```json
"db":{"details":{"database":"PostgreSQL","validationQuery":"isValid()"},"status":"UP"}
```

`details` comes before `status`, so the text never matched. The database was
UP and every other check passed. The test was wrong, not the app.

**Root cause:** the check depended on JSON key order, which no API promises.
**Fix:** check what Actuator already guarantees. `/actuator/health` and
`/actuator/health/db` return **HTTP 200 when UP and 503 when DOWN**. Status
codes don't depend on JSON layout. Before pushing the fix, it was run against
a small fake server that returned the exact body from CI:

- old script: 1 check failed (the CI failure reproduced);
- new script, healthy: 7 of 7 passed;
- new script, db DOWN (503): both health checks failed, as they should.

The lesson for interviews: **a test you've never seen fail, and never seen
pass against the real thing, isn't a test yet.** Session 8 couldn't run this
script, and CI found the problem on its first run. That's the case for CI in
one example.

**Heads-up, merge on the branch:** while this run was working, a second
Claude session (a different session ID, not this scheduled task) pushed its
own fix for the same failure to `agent/v1` (`5f2cf1c`). It was merged, not
overwritten (no force-push). In the conflict the status-code version was
kept, because the other one still matched `"status":"UP"` as a substring of
the whole health document. That substring also appears when a single
component is UP and the overall status is DOWN.

## Decisions (interview framing)

**1. What runs in CI: the full `verify`, including Testcontainers.**
Options: unit tests only (`./mvnw test`, fast, no Docker) / a GitHub
`services: postgres` container plus a test profile pointing at it /
Testcontainers on the runner ← chosen.
GitHub-hosted Ubuntu runners have Docker running, so the integration tests
run in CI exactly as they do on your laptop. Same code path, same
`TestcontainersConfiguration`, nothing CI-specific. A `services:` container
would mean a second way to get a database, used only in CI, which drifts
from the local setup. Unit-only CI would skip the parts most likely to break:
SQL, migrations, HTTP wiring. Cost: Docker image pulls on every run. Measured
today: the test job took 45 s and 35 s on today's two runs (start to finish,
GitHub timestamps).

**2. Two jobs in sequence (`needs: test`), not one job, not parallel.**
One job would be simpler, but then the smoke test's result is buried in the
same log and a test failure hides whether the image builds. Running them in
parallel would be faster, but the image build compiles the same code, so a
compile error would show up twice and the second time with a worse message.
Sequential gives one clear first failure. Cost: the container job (52–57 s
today) waits for the test job.

**3. Triggers: every push to every branch; `pull_request` only for forks.**
`push` on all branches catches a broken commit before a PR exists. The repo
is **public**, so a stranger's PR from a fork never triggers `push` here. It
needs `pull_request`. For a branch in this repo, that would test the same
commit twice, so each job has an `if:` that skips same-repo PRs. The first run
showed the duplicate (one push run and one pull_request run for `d447da6`).
After the fix, the PR run shows as "skipped". We use `pull_request` and not
`pull_request_target`: fork code runs with a read-only token and no secrets.
`pull_request_target` runs with this repo's permissions and is a well-known
way to leak secrets.

**4. Least privilege and guard rails.**
`permissions: contents: read` gives the job token only read access (the
default can be read/write, depending on repo settings). `concurrency` with
`cancel-in-progress` means a new push to a branch cancels the stale run for
the previous commit. `timeout-minutes: 20` stops a hung test from running for
the 6-hour default.

**5. Maven cache via `actions/setup-java` (`cache: maven`).**
The cache key is a hash of `api/pom.xml`: change a dependency and the cache
misses once, then refills. Alternatives were a hand-rolled `actions/cache`
step (same result, more YAML) or no cache (every run downloads every
dependency from Maven Central). The second run's log shows "Cache restored
successfully".

**6. Actions pinned by major version tag (`@v5`), not by commit SHA.**
A tag like `v5` can be moved by the action's owner. If that account were
compromised, the next run would execute their code with our token. Pinning to
a full commit SHA prevents that, and it's what security-strict orgs require.
But without an update bot, SHA pins quietly go stale. For a solo v1 with a
read-only token and no secrets in CI, the blast radius is small, so tags are
defensible. The upgrade is SHA pins plus Dependabot for `github-actions`.
Be ready to say "a tag is mutable, a SHA isn't" if asked.

**7. The smoke test checks status codes, not body text.** See the bug above.
Check what the API guarantees (status codes), not how it happens to format
its output.

**Not done, on purpose:**
- **Branch protection / required checks on `main`.** It's a repo setting, not
  code, and it changes how *you* can merge, so it's your call (see "For
  Daniel").
- **Path filters** (skip Java tests when only `web/` changes, ADR-001's
  consequence). There's no `web/` yet. Revisit in session 10 if the runs
  bother you.
- **Pushing the image anywhere.** That's CD, session 16, and it needs AWS.
- **A build matrix** (several JDKs/OSes). We ship exactly one runtime:
  Temurin 21 on Linux.

ADR-013 in `docs/DECISIONS.md` records these.

## For Daniel

- **Optional, free, 2 minutes:** protect `main` so a red build can't be
  merged. On GitHub: Settings → Rules → Rulesets → New branch ruleset →
  target `main` → enable "Require status checks to pass", then add
  "Build and test (./mvnw verify)" and "Image builds and stack serves (smoke
  test)". This isn't billable, but it changes your own merge flow, so I left
  it to you.
- The CI badge in the README shows "no status" until PR #1 is merged, because
  it tracks `main`.

## Jargon

- **CI (continuous integration):** every change is built and tested
  automatically on a clean machine, so "works on my machine" gets checked
  against "works on a fresh machine".
- **Workflow:** a YAML file in `.github/workflows/` describing when to run and what to run.
- **Event / trigger:** what starts a workflow (`push`, `pull_request`, `workflow_dispatch` = manual button).
- **Job:** a group of steps that runs on one fresh machine. Jobs run in parallel unless `needs:` orders them.
- **Step:** one command (`run:`) or one reusable action (`uses:`) inside a job.
- **Runner:** the machine that runs a job. "GitHub-hosted" means a throwaway VM GitHub provides and deletes afterwards.
- **Action:** a reusable step published in a repo, like `actions/checkout@v5`, referenced by `owner/repo@ref`.
- **`GITHUB_TOKEN`:** a short-lived credential GitHub gives each run. `permissions:` limits what it can do.
- **Concurrency group:** runs sharing a group name don't overlap. `cancel-in-progress` cancels the older one.
- **Artifact (Actions):** a file a run uploads for you to download later, here the test reports on failure.
- **Status check:** the ✓/✗ GitHub attaches to a commit or PR from a job's result. Rulesets can require them before merging.
- **Fork PR:** a PR from someone's copy of the repo. Its code is untrusted, so it gets a read-only token and no secrets.
- **Supply-chain attack:** compromising something you depend on (a library, an action) instead of attacking you directly.

## Quiz

<details>
<summary>1. The smoke test passed in your head in session 8 and failed on CI's first run while the app was healthy. What was wrong, and what's the general lesson?</summary>

It matched `"db":{"status":"UP"` as text, but Actuator writes `details`
before `status`, so the match could never succeed. JSON key order isn't part
of any contract. The fix checks HTTP status (200 vs 503), which Actuator
does guarantee. General lesson: assert on the contract, not the formatting,
and don't trust a check until you've seen it fail for the right reason and
pass against the real system.
</details>

<details>
<summary>2. Why run the Testcontainers tests in CI instead of a GitHub <code>services: postgres</code> container, or just unit tests?</summary>

The runner has Docker, so Testcontainers works unchanged. CI exercises the
exact setup that runs locally, with no CI-only database config to drift.
`services:` would be a second, CI-only path to a database. Unit-only CI would
skip the SQL, migrations and HTTP wiring, where most real breakage happens.
The cost is pulling a Postgres image each run, which is acceptable at today's
measured ~35–45 s per test job.
</details>

<details>
<summary>3. Someone opens a PR from a fork that edits <code>ci.yml</code> to print secrets. What protects you?</summary>

The workflow uses `pull_request`, so fork code runs with a read-only
`GITHUB_TOKEN` and no repository secrets (and there are none in CI today).
`permissions: contents: read` caps the token further. The dangerous variant
is `pull_request_target`, which runs with the base repo's permissions and
secrets. Also, GitHub requires maintainer approval before running workflows
for first-time contributors. Next hardening step: pin actions to commit SHAs
so a hijacked action tag can't run new code.
</details>
