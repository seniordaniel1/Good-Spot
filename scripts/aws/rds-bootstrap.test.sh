#!/usr/bin/env bash
# Tests for rds-bootstrap.sql (session 12), against a real PostgreSQL 16.
#
# RDS never gives you a real superuser. Its master user can create roles and
# databases and nothing more, so SQL that works as `postgres` in Docker can
# fail on RDS. These tests recreate that: they make a NON-superuser master
# with CREATEROLE + CREATEDB, and run the bootstrap file as that user.
#
# What this does NOT test: RDS itself (its rds_superuser role, TLS, network).
#
# Needs psql and a THROWAWAY Postgres 16: it creates and drops roles and
# databases. The server is found through the usual PG* variables and you must
# connect as a superuser, for example:
#   docker run -d --rm --name pg16 -p 55432:5432 -e POSTGRES_PASSWORD=test postgres:16-alpine
#   PGHOST=localhost PGPORT=55432 PGUSER=postgres PGPASSWORD=test \
#     scripts/aws/rds-bootstrap.test.sh
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
bootstrap="$here/rds-bootstrap.sql"
migrations="$here/../../api/src/main/resources/db/migration"

: "${PGHOST:?set PGHOST to a throwaway Postgres, see the header of this file}"
export PGUSER="${PGUSER:-postgres}" PGDATABASE=postgres PGCONNECT_TIMEOUT=5
super() { psql -X -q -At -v ON_ERROR_STOP=1 "$@"; }

# Refuse to touch a server that already has the app's role or database, which
# would mean it isn't throwaway.
if [[ "$(super -c "SELECT count(*) FROM pg_roles WHERE rolname IN ('goodspot','goodspot_admin')")" != 0 ]]; then
  echo "This server already has a goodspot role. Use a throwaway Postgres." >&2
  exit 2
fi

cleanup() {
  super -c "DROP DATABASE IF EXISTS goodspot" \
        -c "DROP ROLE IF EXISTS goodspot" \
        -c "DROP ROLE IF EXISTS bystander" \
        -c "DROP ROLE IF EXISTS goodspot_admin" >/dev/null 2>&1 || true
}
trap cleanup EXIT

super -c "CREATE ROLE goodspot_admin LOGIN CREATEROLE CREATEDB PASSWORD 'master-test'" \
      -c "CREATE ROLE bystander LOGIN PASSWORD 'bystander-test'"

master() { PGUSER=goodspot_admin PGPASSWORD=master-test super "$@"; }
app()    { PGUSER=goodspot PGPASSWORD=app-test PGDATABASE=goodspot super "$@"; }

tests=0
failed=0
out=""
check() { # check DESCRIPTION EXPECTED ACTUAL
  tests=$((tests + 1))
  if [[ "$2" == "$3" ]]; then
    printf '  ok    %s\n' "$1"
  else
    printf '  FAIL  %s\n        expected: %s\n        actual:   %s\n        last output: %s\n' "$1" "$2" "$3" "$out"
    failed=$((failed + 1))
  fi
}
# succeeds CMD... -> prints yes/no, keeps the output for failure messages
succeeds() { if out="$("$@" 2>&1)"; then result=yes; else result=no; fi; }

echo "rds-bootstrap.sql"

succeeds master -f "$bootstrap"
check "runs as an RDS-style master user (not a superuser)" yes "$result"

check "the goodspot database is owned by the goodspot role" goodspot \
  "$(super -c "SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname='goodspot'")"
check "the app role can log in but can't create roles or databases, and isn't superuser" "t|f|f|f" \
  "$(super -c "SELECT rolcanlogin, rolsuper, rolcreaterole, rolcreatedb FROM pg_roles WHERE rolname='goodspot'")"
check "the file sets no password, so none can be committed by accident" t \
  "$(super -c "SELECT rolpassword IS NULL FROM pg_authid WHERE rolname='goodspot'")"

succeeds master -f "$bootstrap"
check "running it a second time is harmless" yes "$result"

succeeds master -c "ALTER ROLE goodspot PASSWORD 'app-test'"
check "the master user can set the app role's password (what \\password does)" yes "$result"

for file in "$migrations"/V*.sql; do
  succeeds app -f "$file"
  check "the app role can apply $(basename "$file")" yes "$result"
done
check "and then read the seeded courts" 4 "$(app -c 'SELECT count(*) FROM court' 2>&1 || true)"

PGUSER=bystander PGPASSWORD=bystander-test PGDATABASE=goodspot succeeds super -c 'SELECT 1'
denied=no; [[ "$out" == *'permission denied for database "goodspot"'* ]] && denied=yes
check "another role on the server is refused by the goodspot database" yes "$denied"

echo
if (( failed > 0 )); then
  echo "$failed of $tests checks failed."
  exit 1
fi
echo "All $tests checks passed."
