#!/usr/bin/env bash
# Smoke test for the containerised stack (session 8).
#
# Builds the API image, starts Postgres + API with Docker Compose, waits until
# both containers report healthy, then checks the running container from the
# outside, the way a user (or a deploy pipeline) would.
#
# This is not a replacement for `./mvnw verify`. The Maven tests check the
# code; this checks the packaging: the image builds from a clean clone, the
# container starts, reaches Postgres over the Compose network (db:5432, not
# localhost:5433), runs the Flyway migrations and serves requests.
#
# Usage (from the repo root; on Windows use Git Bash):
#   scripts/smoke-test.sh
# The stack is left running afterwards. `docker compose down` stops it.
set -euo pipefail

cd "$(dirname "$0")/.."

BASE_URL="${BASE_URL:-http://localhost:8080}"
failures=0

pass() { printf '  ok    %s\n' "$1"; }
fail() { printf '  FAIL  %s\n' "$1"; failures=$((failures + 1)); }

# status_of URL -> prints only the HTTP status code (000 if no connection).
status_of() { curl -s -o /dev/null -w '%{http_code}' "$1" || true; }

# expect_status PATH WANT -> pass if GET PATH returns HTTP status WANT.
expect_status() {
  local code
  code="$(status_of "${BASE_URL}$1")"
  if [[ "$code" == "$2" ]]; then
    pass "GET $1 is $2"
  else
    fail "GET $1 is ${code}, expected $2"
  fi
}

echo "Building and starting the stack (first build downloads Maven and dependencies)..."
# --wait blocks until every service with a healthcheck reports healthy, and
# fails if one turns unhealthy or the timeout passes.
if ! docker compose up -d --build --wait --wait-timeout 240; then
  echo "Stack did not become healthy. Last API logs:"
  docker compose logs --tail 80 api || true
  exit 1
fi

echo "Checking the running API at ${BASE_URL}"

# 1. Health: the app is up AND its database check passes, which proves the
#    container reached Postgres at db:5432 with the Compose-supplied credentials.
#    The db component is read from its own path, /actuator/health/db, rather
#    than pattern-matched inside the full document: Jackson writes "details"
#    before "status", so key order is not something to match on.
health="$(curl -s "${BASE_URL}/actuator/health" || true)"
db_health="$(curl -s "${BASE_URL}/actuator/health/db" || true)"
if [[ "$health" == *'"status":"UP"'* && "$db_health" == *'"status":"UP"'* ]]; then
  pass "GET /actuator/health is UP, including db"
else
  fail "GET /actuator/health -> ${health:-<no response>}; /db -> ${db_health:-<no response>}"
fi

# 2. Flyway ran inside the container: the seeded courts are queryable.
#    Point: central Clifton, NJ. All four seed courts are within 15 km.
courts="$(curl -s "${BASE_URL}/courts?lat=40.8584&lng=-74.1638&radiusKm=15" || true)"
# "|| true": grep exits 1 on zero matches, which set -e + pipefail would
# turn into a silent exit instead of a reported failure.
count="$( { grep -o '"id":' <<<"$courts" || true; } | wc -l | tr -d ' ')"
if [[ "$count" == "4" ]]; then
  pass "GET /courts near Clifton returns the 4 seeded courts"
else
  fail "GET /courts near Clifton returned ${count} courts: ${courts:-<no response>}"
fi

# 3. The scoring path works in the container. 200 even if NWS is unreachable
#    from here (lower confidence, not an error -- session 7).
expect_status /courts/1/busyness 200

# 4. Error handling survived packaging.
expect_status /courts/999/busyness 404

# 5. The JVM does not run as root inside the container.
uid="$(docker compose exec -T api id -u | tr -d '\r' || true)"
if [[ -n "$uid" && "$uid" != "0" ]]; then
  pass "API process runs as non-root (uid ${uid})"
else
  fail "could not confirm a non-root API process (uid '${uid}')"
fi

# 6. Only health and info are exposed from Actuator (session 1's setting
#    must still hold in the image).
expect_status /actuator/env 404

if (( failures > 0 )); then
  echo "${failures} check(s) failed."
  exit 1
fi
echo "All smoke checks passed."
