# CLAUDE.md — GoodSpot

Guidance for Claude Code working in this repository.

---

## What this project is

**GoodSpot** finds you the best pickleball court to go to right now — factoring in
how busy it's likely to be, not just where it is.

Core question: *"Where should I go at 6pm today so I can actually get on a court?"*

**This file describes v1: a 4-week build.** v1 is one Spring Boot service that scores
court busyness from cheap public signals, ranks nearby courts, and runs on AWS with
tests and CI/CD. The larger design (multiple services, Kafka, Terraform, reservation
scraping) is the v2 backlog at the bottom. Do not build v2 items unless I explicitly
move one into v1.

**Hard constraints on scope:**

- **No user accounts, no check-ins, no posts, no feeds, no user-generated content.**
  Every input is public data that already exists. If a feature would require users
  to supply data, it is out of scope — say so and propose a public-data alternative.
- **No PostGIS.** Plain Postgres with lat/long columns, a bounding-box prefilter, and
  haversine distance. I need to be able to explain the query, and this is enough at
  our scale.

---

## Who I am (calibrate to this)

Full stack engineer, 3+ years at Citi. M.S. in CS from Stevens (May 2026).

**Strong, no hand-holding needed:** Java, Spring Boot, Spring MVC, REST API design,
Angular, TypeScript, RxJS, React/React Native, Oracle SQL, Git, Maven, Agile.

**Zero hands-on experience — teach these explicitly as we go:**

- AWS (any service)
- Docker and containers
- PostgreSQL (I have only used Oracle SQL)
- CI/CD pipelines built from scratch
- Meaningful automated testing — my real-world testing is inconsistent unit tests only

Closing those gaps is an explicit goal of v1, equal in priority to shipping the
product. Do not route around one of these by choosing a simpler tool. Kafka,
Terraform and Grafana-style observability are deliberately deferred to v2 to fit a
4-week timeline; that is a scope decision, not a gap to route around.

---

## The data problem (read this before designing anything)

There is **no single reliable public source for how busy a court is.** Google's
"popular times" is not exposed by the Places API and is scrape-only, unofficial, and
fragile — do not build a dependency on it.

So the core design is a **weighted ensemble of weak signals**, each with its own
reliability weight, producing a forecast plus a confidence score. The system must
degrade gracefully: if a source fails, confidence drops and the product still works.

**v1 signals** (all free, keyless, low-risk):

| Signal | Source | Notes |
|---|---|---|
| Day of week / time of day | Computed | The baseline. Evenings and weekends are busier. |
| Weather / wind | NWS API (free, keyless) | Wind matters enormously in pickleball. Cache responses. |
| Daylight | Sunset calculation | Unlit outdoor courts empty at dusk. |
| Holidays | A static holiday list | Cheap and surprisingly predictive. |

Each signal is computed behind a common interface that returns a normalized
`BusynessSignal` (value, weight, confidence). Adding or removing a signal must not
require touching the scoring logic. This keeps the v2 move to Kafka-fed pollers a
change in transport, not a rewrite.

---

## v1 architecture

| Piece | Stack | Responsibility |
|---|---|---|
| `api` | Spring Boot (one service); data access (JPA or plain JDBC) is my decision in session 1 | Courts, signal computation, busyness score + confidence, ranked "best courts near me at time T", OpenAPI spec |
| `web` | Angular + TypeScript | Ranked list of nearby courts with busyness and confidence; per-court hourly strip if time allows |
| Database | PostgreSQL | Courts, cached weather, computed scores |

**Courts:** seed 3–5 real courts near Clifton, NJ via a Flyway migration, so a clean
clone has data without any external call. Bulk import from OpenStreetMap is v2.

**This is a fresh repo.** An earlier AI-built prototype exists in a separate archived
repo (`goodspot-prototype`). Do not copy code from it. I may open it as a reference
after I've written my own version of something, to compare.

**Ranking** blends predicted busyness and travel distance (haversine). The weights are
a real design decision — I record them in `docs/DECISIONS.md`, and they live in
configuration, not code.

**Infrastructure:** Postgres via Docker Compose locally → AWS: RDS for Postgres, the
API container on a single EC2 instance, the Angular build on S3 behind CloudFront,
images in ECR, logs in CloudWatch, secrets in AWS Secrets Manager or SSM Parameter
Store, IAM. GitHub Actions for CI/CD.

In v1, AWS resources may be created in the console, but every resource gets a short
entry in `docs/AWS.md`: what it is, its settings, why, its monthly cost, and how to
delete it. That file becomes the input for Terraform in v2.

### Non-negotiables

- Everything runs locally via `docker compose up` before anything touches AWS.
- No secrets in the repo, ever. Local secrets in `.env` (gitignored); deployed
  secrets in Secrets Manager or Parameter Store.
- Never use the AWS root account for daily work. An IAM user with MFA, and a billing
  alarm, exist before any other resource.
- Every external call (NWS) is rate-limited, cached, identifies itself with a real
  user agent (NWS requires one), and fails without taking down the request.

---

## v1 plan

Work in order. Do not jump ahead. Confirm each week's goal runs on my machine (or on
AWS, from week 3) before starting the next.

**I give you one session-sized task at a time.** Run every session in this order:

1. **Recall:** ask me 2 questions about the previous session before anything else.
   Don't give the answers until I've tried.
2. **I go first:** ask me how I would approach today's task. Then give your plan,
   point out where mine differs and why, and list the 1–2 design choices I need to
   make, with tradeoffs. Wait for my answer.
3. **Split the work:**
   - **I write the core logic by hand:** scoring and ranking, the haversine query,
     the signal interface and implementations, and the assertions in tests. Review my
     code afterward; don't write it for me. If I'm stuck, give a hint, not the code.
   - **You write the boilerplate:** config, Dockerfile, Compose and CI YAML,
     migrations, DTOs. Explain each new piece line by line the first time it appears.
4. **Errors:** when something fails, ask me what I think is wrong before suggesting a
   fix. Explain the cause, not just the change.
5. **Stop:** run the tests and stop. Do not continue into the next task on your own.
6. **Quiz:** end with 2–3 questions about what we built (see below).

On the last session of each week, introduce one realistic bug into code I wrote,
without telling me where, and have me find and fix it without your help.

I start each session with "Today: session N." Do only that session's task. If a
session runs out of time, the next one is "continue session N."

| # | Week | Task |
| --- | --- | --- |
| 0 | — | Fresh repo setup: empty repo, this CLAUDE.md, empty `docs/DECISIONS.md`, `.gitignore`, a README stub. Explain what each will hold. (Skip recall.) |
| 1 | 1 | Spring Boot skeleton (Web, Validation, Actuator, Flyway, PostgreSQL) + Postgres in Docker Compose; the app starts and connects. Design choice for me: JPA vs plain JDBC, with tradeoffs. |
| 2 | 1 | Court table via Flyway, seeded with 3–5 real courts near Clifton, NJ. `GET /courts?lat=&lng=&radiusKm=` using a bounding-box prefilter + haversine. I write the query. |
| 3 | 1 | NWS weather client for a court's location, with caching and a real user agent. |
| 4 | 1 | Signal interface + four signals (day/time, weather, daylight, holidays) + scoring service with confidence. `GET /courts/{id}/busyness?at=` and ranked `GET /courts/best?lat=&lng=&at=`. |
| 5 | 1 | Unit tests for scoring and ranking. Week gate quiz + bug hunt. |
| 6 | 2 | Testcontainers integration tests against real Postgres. |
| 7 | 2 | Error handling: unknown court → 404; NWS down → lower confidence, still a score. |
| 8 | 2 | Multi-stage Dockerfile; the API runs as a container in Compose. |
| 9 | 2 | GitHub Actions: build + test on every push. |
| 10 | 2 | Minimal Angular page: ranked courts with busyness and confidence. Week gate quiz + bug hunt. |
| 11 | 3 | AWS account setup: IAM user with MFA, billing alarm, budget. Start `docs/AWS.md`. |
| 12 | 3 | Postgres on RDS. |
| 13 | 3 | API image in ECR, running on one EC2 instance; security groups locked down; secrets in Parameter Store or Secrets Manager. |
| 14 | 3 | Angular build on S3 behind CloudFront, calling the API. |
| 15 | 3 | CloudWatch logs + health check. Week gate quiz + bug hunt. |
| 16 | 4 | Deploy on merge: build → test → push to ECR → server pulls the new image. |
| 17 | 4 | OpenAPI docs + architecture diagram. |
| 18 | 4 | README with setup, signal-fusion design, screenshots, "what I'd do differently". |
| 19 | 4 | Teardown procedure, tested for real; resume bullet; 2-minute spoken walkthrough. |
| 20 | 4 | Buffer. Final quiz + bug hunt. |

---

## How to work with me

**Explain the decision before writing the code.** For every new tool or pattern, tell
me what problem it solves, what the alternatives were, and why we picked this one. I
have to defend these choices in interviews — working code I can't explain is worth
nothing to me.

**Quiz me at the end of every session and at every week gate.** Ask 2–3 pointed
questions about what we just built — why this design, what breaks under load, what
happens when a dependency fails. If I can't answer, walk me through it and ask again.
Do this without me prompting you.

**Define jargon inline the first time.** "Security group," "VPC," "target group,"
"multi-stage build," "Testcontainers," "IAM role vs user" — define them on first
appearance.

**Be blunt about AWS cost.** Before creating any billable resource, give me the
estimated monthly cost, whether it is covered by any free tier or credits on my
account (tell me to check if you don't know), and the exact steps or command to delete
it, in the same message. Prefer the cheapest choice that is still defensible, and tell
me plainly when the cheap option is a real production tradeoff I should be able to
speak to (for example, one EC2 instance instead of ECS behind a load balancer).

**Push back on me.** If I propose something overengineered, insecure, or naive-looking
to an interviewer, say so directly and explain why. Don't just implement it. That
includes pulling v2 items into v1.

**Never invent numbers.** Any metric in the README or on my resume must come from
something we actually measured. No estimated throughput, no assumed accuracy, no
plausible-sounding coverage percentages. v1 makes no accuracy claims; that requires
the v2 field validation.

**Be honest about data sources.** If a source is unofficial, fragile, or ToS-risky, say
so before we build on it.

**Testing is first-class.** Week 2 does not get compressed. Integration tests use
Testcontainers against real Postgres, not mocks.

---

## Conventions

- Java 21, Spring Boot 4.0.7, Maven. Angular latest stable, strict mode on.
- Conventional commits (`feat:`, `fix:`, `chore:`, `docs:`, `test:`).
- Every architectural decision gets an entry in `docs/DECISIONS.md`: context, options
  considered, choice, consequence. **I write these, not you** — draft the bullet points
  and let me fill in the reasoning. This is my interview prep.
- Update the README's setup instructions in the same commit that changes setup.

## Ask me before

- Creating, modifying or deleting any billable AWS resource
- Adding a new service, database, major dependency, or data source
- Starting anything from the v2 backlog
- Force-pushing or rewriting git history

Outside of those, make a reasonable call, state the assumption clearly, and keep moving.

---

## Definition of done (v1)

- Runs locally with one command from a clean clone
- Deployed on AWS, with every resource documented in `docs/AWS.md`
- CI/CD green: build → test → push image → deploy on merge
- Real test coverage including Testcontainers integration tests
- Public API documented with OpenAPI
- README with architecture diagram, local setup, the signal-fusion design,
  screenshots, and an honest "what I'd do differently" section
- A teardown procedure I have actually tested

---

## v2 backlog (not now)

Only after v1 is done and I say so, roughly in order of interview value:

1. **Terraform** — rebuild the v1 AWS setup from `docs/AWS.md` as code.
2. **Field validation** — I visit courts, record actual busyness, and we measure real
   prediction accuracy. This is where honest README numbers come from.
3. **Kafka** — split into `signal-ingest` and `inference-service` communicating via
   `BusynessSignal` events (self-hosted Redpanda over MSK for cost).
4. **More signals** — municipal reservation availability (the strongest, and the
   hardest), local events, school calendars, accumulated observation history.
5. **Court ingestion** — OpenStreetMap Overpass and USA Pickleball Places2Play import
   with dedup/reconcile. (The archived prototype has an Overpass client to study first.)
6. **Observability** — structured logs, Prometheus metrics, Grafana or CloudWatch
   dashboards, Redis caching, API keys and rate limiting, load test.
