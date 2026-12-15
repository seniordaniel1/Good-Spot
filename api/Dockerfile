# syntax=docker/dockerfile:1
#
# GoodSpot API image (session 8). Multi-stage build: three stages, one image.
#
#   build    JDK + Maven wrapper. Compiles the code and packages the jar.
#   extract  Splits the Spring Boot jar into layers (libraries vs our code).
#   runtime  JRE only + the extracted layers. This is the image that ships.
#
# Only the last stage ends up in the final image. The JDK, Maven, the source
# code and ~/.m2 stay behind in the earlier stages, so the shipped image is
# smaller and has less in it for an attacker to use.
#
# Build context is api/ (see docker-compose.yml). Build by hand with:
#   docker build -t goodspot-api:local api

# ---------------------------------------------------------------------------
# Stage 1: build
# ---------------------------------------------------------------------------
# Same Java version as pom.xml. "noble" = Ubuntu 24.04. Pinned by tag; see
# docs/sessions/session-8.md for why not by digest yet.
FROM eclipse-temurin:21-jdk-noble AS build
WORKDIR /workspace

# Everything the build reads. Any change here reruns the RUN below; the
# cache mount is what keeps that rerun from downloading everything again.
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY src/ src/

# --mount=type=cache keeps ~/.m2 (downloaded dependencies, and the Maven
# distribution the wrapper fetches) between builds on this machine, outside
# the image. A rebuild after a code change downloads nothing.
# "sh ./mvnw" rather than "./mvnw": works even if the execute bit was lost
# on a Windows checkout.
# -DskipTests: the image build is packaging, not testing. Tests run in CI
# (session 9) with `./mvnw verify`; the integration tests need a Docker
# daemon, which isn't available inside `docker build` anyway.
RUN --mount=type=cache,target=/root/.m2 \
    sh ./mvnw --batch-mode --no-transfer-progress -DskipTests package \
 && cp target/api-*.jar /workspace/application.jar

# ---------------------------------------------------------------------------
# Stage 2: extract
# ---------------------------------------------------------------------------
# Spring Boot's "tools" jar mode splits the fat jar into folders by how often
# they change: dependencies (rarely), spring-boot-loader (rarely),
# snapshot-dependencies (sometimes), application (every commit).
# Command per the Spring Boot 4.0 reference, "Dockerfiles" page.
FROM eclipse-temurin:21-jre-noble AS extract
WORKDIR /extract
COPY --from=build /workspace/application.jar application.jar
RUN java -Djarmode=tools -jar application.jar extract --layers --destination extracted

# ---------------------------------------------------------------------------
# Stage 3: runtime
# ---------------------------------------------------------------------------
FROM eclipse-temurin:21-jre-noble AS runtime

# A dedicated unprivileged user. Containers run as root by default; if the
# app were ever exploited, root in the container is one kernel bug away from
# root on the EC2 host.
# Fixed numeric ids: USER below uses the number, so a platform that checks
# "is this non-root?" (Kubernetes runAsNonRoot, for one) can verify it without
# reading /etc/passwd inside the image.
RUN groupadd --system --gid 10001 goodspot \
 && useradd --system --uid 10001 --gid goodspot --no-create-home \
      --shell /usr/sbin/nologin goodspot

WORKDIR /application

# One COPY per layer, least-changing first. Each becomes its own image layer,
# so a code-only change re-pushes (and the server re-pulls) only the small
# "application" layer, not every library. Files stay owned by root and
# read-only to the app user: the app can run its code but not change it.
COPY --from=extract /extract/extracted/dependencies/ ./
COPY --from=extract /extract/extracted/spring-boot-loader/ ./
COPY --from=extract /extract/extracted/snapshot-dependencies/ ./
COPY --from=extract /extract/extracted/application/ ./

USER 10001:10001

# Documentation only: tells readers (and tools) the app listens on 8080.
# Publishing the port to the host is docker-compose.yml's job.
EXPOSE 8080

# The JVM sizes its heap from the container's memory limit, not the host's.
# Its default is 25% of that limit, which wastes most of a small instance.
# 75% leaves room for metaspace, thread stacks and the OS. JAVA_TOOL_OPTIONS
# is read by every JVM and can be overridden at `docker run -e`.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75.0"

# Docker marks the container healthy/unhealthy from this. Compose waits on it
# (`up --wait`), and it travels with the image to EC2 in session 13.
# /actuator/health includes the db check, so "healthy" means "can serve".
# start-period: Flyway + Spring startup; failures in that window don't count.
# curl ships in the eclipse-temurin Ubuntu images. "|| exit 1" matters:
# Docker reads exit 0 as healthy and 1 as unhealthy, and reserves other codes;
# curl -f exits 22 on an HTTP error, so it is folded into 1.
HEALTHCHECK --interval=10s --timeout=3s --start-period=60s --retries=3 \
  CMD ["sh", "-c", "curl -fsS -o /dev/null http://localhost:8080/actuator/health || exit 1"]

# Exec form (a JSON array), not shell form: java runs as PID 1 and receives
# SIGTERM from `docker stop` directly, so Spring shuts down gracefully instead
# of being killed after the 10-second timeout.
# application.jar here is the small launcher jar from the extract step; it
# finds the libraries in lib/ next to it.
ENTRYPOINT ["java", "-jar", "application.jar"]
