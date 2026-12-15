# Session 8: Multi-stage Dockerfile, API in Compose

**Status:** built on `agent/v1`, 2026-12-11. **The image was not built and
the container was not run here.** This environment has no Docker daemon,
and both Docker Hub and Maven Central are blocked (HTTP 403 from the proxy).
What did run is listed under Verification. On your machine:
`scripts/smoke-test.sh` (Git Bash) gives the real answer in one command.

## What was built

Before this session, `docker compose up` started Postgres only, and the API
ran on your JDK via `./mvnw spring-boot:run`. Now Compose also builds and
runs the API as a container. A clean clone needs only Docker to run the
whole backend. That's the CLAUDE.md non-negotiable ("everything runs locally
via `docker compose up`"). It's also the image that ECR and EC2 will use in
sessions 13 and 16.

| File | What it does |
|---|---|
| `api/Dockerfile` | Three stages: **build** (JDK + Maven wrapper compile the jar), **extract** (split the Spring Boot jar into layers), **runtime** (JRE + layers, non-root, healthcheck). Only the runtime stage ships. |
| `api/.dockerignore` | Keeps `target/`, IDE files and any `.env` out of the build context. |
| `docker-compose.yml` | New `api` service: waits for `db` to be healthy, gets `db:5432` and the credentials through environment variables, publishes 8080. |
| `scripts/smoke-test.sh` | `docker compose up --build --wait`, then 6 outside-in checks: health (including db) UP, 4 seeded courts near Clifton, `/courts/1/busyness` 200, `/courts/999/busyness` 404, process uid ≠ 0, `/actuator/env` not exposed. |
| `.env.example`, `README.md` | `NWS_USER_AGENT` for the container; setup now shows "everything in Docker" and "API from IDE + `docker compose up -d db`". |

No Java code changed. The app was already configured by environment variables
(session 1), so pointing it at `db:5432` is configuration, not code.

### How a request reaches Postgres now

```
your browser ──localhost:8080──▶ [api container :8080] ──db:5432──▶ [db container :5432]
your GUI client ──localhost:5433────────────────────────────────▶ [db container :5432]
```

Compose puts both containers on one private network and gives each one a DNS
name equal to its service name. Inside the `api` container, `localhost` is
the API container itself, which is why the URL is `db:5432` and not
`localhost:5433`.

## Decisions (interview framing)

**1. Build the jar inside Docker (multi-stage), not on the host.**
Options: copy a host-built jar into a one-stage image (the Spring Boot docs'
example) / Cloud Native Buildpacks (`./mvnw spring-boot:build-image`) / Jib /
multi-stage Dockerfile that compiles inside Docker ← chosen.
A host-built jar means a clean clone needs a JDK *and* Docker, and the image
depends on whatever JDK is on that machine. Buildpacks and Jib build a good
image with no Dockerfile, but that's the point: they hide the thing v1 exists
to teach (CLAUDE.md: don't route around a gap with a simpler tool). Multi-stage
gives a reproducible build that needs only Docker, and a small runtime image
with no compiler in it. Cost: in CI the code is compiled twice, once by
`./mvnw verify` for tests and once inside `docker build`. Session 16 can
reuse the CI jar if that time matters. Measure it first.

**2. Base image: `eclipse-temurin:21-jre-noble`.**
Options: the JDK image as runtime (bigger, ships a compiler) / Alpine JRE
(smaller, but musl libc instead of glibc, which occasionally bites native
libraries) / distroless Java (no shell, no package manager, smallest attack
surface, but no `curl` for a healthcheck and no shell to debug with) /
Temurin JRE on Ubuntu 24.04 ← chosen. It's the same vendor as the build
stage, it's glibc, and it has `curl` for the healthcheck (checked against
the adoptium/containers Dockerfile). Distroless is the upgrade path once
there's a load balancer health check instead of a Docker one.

**3. Layered jar, not the fat jar.**
`java -Djarmode=tools -jar app.jar extract --layers` splits the jar into
dependencies / loader / snapshot-dependencies / application, and each gets
its own `COPY`, so its own image layer. Libraries change rarely, your code
changes every commit. On a code-only change, `docker push` to ECR and
`docker pull` on EC2 move only the small application layer. Copying the fat
jar would make every push re-upload every library. Command taken from the
Spring Boot 4.0 reference "Dockerfiles" page.

**4. Non-root user with a fixed numeric id (10001).**
Containers run as root unless told otherwise. Root inside a container shares
the host kernel, so a container escape lands as root on the EC2 instance.
The app files stay owned by root, so the app can read its code but not
rewrite it. The id is numeric so a platform can check "non-root" without
reading `/etc/passwd` (hadolint DL3066 flagged the name-only version).

**5. Healthcheck in the image, not only in Compose.**
`HEALTHCHECK` calls `/actuator/health`, which includes the database check.
"Healthy" means "can actually serve", not just "process exists". It lives
in the Dockerfile so it travels with the image to EC2. Compose's
`up --wait` and the smoke test use it today. `|| exit 1` is required because
Docker reserves exit codes other than 0 and 1, and `curl -f` exits 22 on an
HTTP error.

**6. Tests are skipped inside `docker build`.**
`-DskipTests` on purpose. The integration tests start Postgres with
Testcontainers, which needs a Docker daemon, and `docker build` doesn't have
one. Testing belongs to `./mvnw verify` in CI (session 9). The image build is
packaging only. Risk: someone builds and ships an image from untested code.
Session 16's pipeline order (test → build → push) closes that gap.

**7. Tag-pinned base images, not digest-pinned.**
`21-jre-noble` moves when Temurin ships a security patch, so a rebuild gets
it without a change. A digest pin (`@sha256:…`) is fully reproducible but
freezes security fixes until someone bumps it, which needs an update bot
(e.g. Dependabot) to be safe. For a solo v1, tag-pinning is the defensible
choice. Say "reproducible vs patched" if asked.

**8. Heap: `-XX:MaxRAMPercentage=75.0`.**
The JVM is container-aware and sizes its heap from the container's memory
limit, but its default maximum is 25% of it. On a small EC2 instance that
leaves most memory unused. 75% leaves headroom for metaspace, threads and
the OS. Set through `JAVA_TOOL_OPTIONS` so `docker run -e` can override it
without rebuilding. Not tuned against measurements; revisit with CloudWatch
memory data in session 15.

**Not done, on purpose:** a CDS / AOT-cache training run (faster startup).
The Spring docs' recipe starts the application context during the build,
which here means Flyway connecting to Postgres while `docker build` runs.
Not worth the complexity for one instance.

ADR-012 in `docs/DECISIONS.md` records these.

## Things worth knowing

- **`depends_on` + `condition: service_healthy`.** Plain `depends_on` only
  waits for the db container to *start*. Postgres needs a few more seconds
  to accept connections, and Flyway runs at app startup, so without the
  condition the API would crash on first boot and `restart: unless-stopped`
  would paper over it.
- **Empty env var ≠ unset.** In Compose, `NWS_USER_AGENT: ${NWS_USER_AGENT}`
  with nothing set passes an *empty string*. Spring's `${NWS_USER_AGENT:default}`
  treats empty as "set", so NWS would get a blank User-Agent. That's why the
  default is repeated in `docker-compose.yml`.
- **Port 8080 conflicts.** The `api` container and `./mvnw spring-boot:run`
  both want host 8080. For IDE work: `docker compose up -d db`.
- **`sh ./mvnw`** in the Dockerfile, because a Windows checkout can lose the
  execute bit. `.gitattributes` already forces LF for `mvnw`, `Dockerfile`
  and `*.sh`; CRLF would break them inside a Linux container.
- **The wrapper downloads Maven itself.** `distributionType=only-script`
  means no wrapper jar; the script fetches Maven with curl/wget. Without
  `unzip` in the image it switches to the `.tar.gz` (checked in `mvnw`).

## Verification: what actually ran here

- **Did not run:** `docker build`, `docker compose up`, the smoke test for
  real, `./mvnw verify`. No Docker daemon, and Docker Hub and Maven Central
  both returned 403. The Dockerfile has **never produced an image**.
- **Did run:**
  - `docker compose config`: the Compose file parses, and the `api` service
    resolves to `jdbc:postgresql://db:5432/goodspot` with the default
    credentials and User-Agent. Exit 0.
  - `hadolint 2.15.1` on `api/Dockerfile`: clean (exit 0) after two fixes it
    flagged: exec-form `HEALTHCHECK` and a numeric `USER`.
  - `shellcheck` and `bash -n` on `scripts/smoke-test.sh`: clean.
  - The smoke test's own logic, against a fake API (a small Python server
    returning Spring-shaped responses) and a fake `docker` command. Broken
    stack: 6 of 6 checks failed and it exited 1. Correct stack: 6 of 6 passed
    and it exited 0. The first broken-stack run found a real bug in the
    script: with zero courts, `grep` exits 1, and `set -e` + `pipefail`
    killed the script silently instead of reporting. Fixed, then both runs
    were repeated.
- **Checked against docs, not by running:** the `jarmode=tools extract
  --layers` command and layer folder names (Spring Boot 4.0 reference,
  "Dockerfiles"); `curl` being in the Temurin Ubuntu JRE image
  (adoptium/containers `21/jre/ubuntu/noble/Dockerfile`).

**On your machine:** Docker Desktop running, then from the repo root in Git
Bash: `scripts/smoke-test.sh`. If it fails, likely causes in order: (1) the
build stage, e.g. Maven can't download, see `docker compose build api`
output; (2) the app can't reach the db, see `docker compose logs api`;
(3) a check's expectation, e.g. if NWS is slow, `/busyness` should still be
200. Read the first error before changing anything.

## Jargon

- **Image:** a read-only, layered filesystem snapshot plus a start command. **Container:** a running instance of an image.
- **Layer:** one filesystem diff in an image, created by a `COPY`/`RUN` step. Layers are cached and shared, and only changed ones are pushed or pulled.
- **Multi-stage build:** several `FROM` sections in one Dockerfile. Later stages copy just the files they need from earlier ones, and only the last stage ships.
- **Build context:** the folder sent to Docker for a build (`api/` here). `.dockerignore` trims it.
- **BuildKit cache mount:** a directory (here `~/.m2`) kept between builds on the build machine but never stored in the image.
- **Base image:** the image a stage starts `FROM`.
- **JDK vs JRE:** JDK = compiler + tools + runtime; JRE = runtime only.
- **Distroless:** images with only the app runtime: no shell, no package manager.
- **Healthcheck:** a command Docker runs periodically to mark a container healthy or unhealthy.
- **Exec form vs shell form:** `["java","-jar",…]` runs java directly as PID 1; `java -jar …` runs it under `/bin/sh`, which doesn't forward `docker stop`'s SIGTERM.
- **PID 1:** the first process in a container. It receives signals from Docker.
- **Compose network / service DNS:** Compose's private network where each service is reachable by its name (`db`).
- **Image digest:** a content hash (`sha256:…`) that names exactly one image build, unlike a tag, which can move.

## Quiz

<details>
<summary>1. Why does the API container connect to <code>db:5432</code>, while your GUI client uses <code>localhost:5433</code>?</summary>

They are on different networks. Inside the Compose network, every service is
reachable by its service name, and Postgres listens on its container port,
5432. The `5433:5432` mapping only publishes the port on your *host*, for
things running outside Docker. Inside the API container, `localhost` means
the API container itself, where nothing listens on 5433. On AWS the same
env var will hold the RDS endpoint instead, with no code change.
</details>

<details>
<summary>2. You change one line in <code>BusynessScorer</code> and redeploy. Which image layers get pushed to ECR, and why does that depend on the extract stage?</summary>

Only the `application` layer: your classes and resources. The dependencies,
loader and snapshot layers are byte-identical to last time, so the registry
already has them and EC2 already has them cached. If the runtime stage
copied the fat jar instead, that one file would change every build, and every
deploy would re-upload and re-download every library.
</details>

<details>
<summary>3. Postgres is down when the API container starts. Walk through what happens.</summary>

With `docker compose up`, the API doesn't start until `db` passes
`pg_isready` (`condition: service_healthy`). If Postgres dies *after* that,
the running app's `/actuator/health` turns DOWN (503), the Docker
healthcheck fails 3 times and marks the container `unhealthy`, and requests
that need the database get session 7's 503. Docker does **not** restart an
unhealthy container on its own. `restart: unless-stopped` only restarts on
exit. That gap is something to raise when we put this on EC2 (session 13).
</details>
