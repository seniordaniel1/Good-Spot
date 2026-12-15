# Session 12: Postgres on RDS

**Status: Waiting on Daniel.** Prepared on `agent/v1`, 2026-12-15. I have no
AWS access, so no database exists yet. Everything needed to create, check and
delete it is in the repo.

| What | Result |
|---|---|
| `rds-bootstrap.test.sh`, against a real PostgreSQL 16 here | 11 checks, 11 passed |
| `check-rds.test.sh` (fake `aws`) | 56 checks, 56 passed |
| `check-account-baseline.test.sh` (session 11, plus a new Windows case) | 28 checks, 28 passed |
| Create, check and delete commands from `docs/AWS.md`, run with AWS CLI v1 against `moto`, a local imitation of AWS | all ran; version lookup returned nothing because `moto` has no version list, so I supplied one |
| The same commands on real AWS | **not run**: no AWS access |
| `./mvnw verify` | **not run here** (no Docker, Maven Central blocked). No Java changed. CI runs it on push |

## What you need to do

1. Finish session 11 (`check-account-baseline.sh` exits 0).
2. **Wait for session 13** and do both in one sitting. The database bills by
   the hour and nothing can use it until the API is on EC2.
3. Then follow [`docs/AWS.md`](../AWS.md), "Session 12", steps 1–5.

**Cost:** about $14/month at list price. Credits or the legacy free tier pay
for it. If your account has neither, stop before step 3.

## What was built

| File | What it does |
|---|---|
| `docs/AWS.md` | Session 12 steps, and entries 6–9 (firewalls, passwords, database, temporary terminal) with settings, cost and delete commands |
| `scripts/aws/rds-bootstrap.sql` | Run once: gives the API its own role and database |
| `scripts/aws/rds-bootstrap.test.sh` | Runs that SQL as a non-superuser, then applies the Flyway migrations as the app's role |
| `scripts/aws/check-rds.sh` + tests | Read-only: does the real instance match the documented settings? |
| `scripts/aws/check-account-baseline.sh` | Fix: Windows line endings from the AWS CLI made correct values look wrong |
| `.github/workflows/ci.yml` | Runs the new tests, with a throwaway Postgres 16 |

No API code changed. It already reads its database address, user and password
from environment variables.

## Decisions (interview framing)

**1. The database trusts a security group, not an address (ADR-018).**
The only inbound rule is "port 5432 from anything wearing `goodspot-api`".
Replace the server and the rule still holds. With an IP rule, a new server
means a broken app or a stale hole in the firewall.

**2. No public address, even though it makes my own access harder (ADR-018).**
A public database with a tight firewall is one wrong rule from being exposed.
Without a public address, a wrong rule alone isn't enough. The price is that a
laptop can't connect, so admin work happens from a terminal inside the VPC.

**3. Single-AZ (ADR-018).**
Multi-AZ keeps a standby in another data center and fails over to it, for
twice the cost. This data can be rebuilt and v1 promises no uptime. With user
data, the answer changes.

**4. The API doesn't use the master password (ADR-019).**
It gets a role that owns one database. The next step up is a separate role for
migrations, so the running app can't drop tables.

**5. Parameter Store over Secrets Manager (ADR-018).**
Both encrypt. Secrets Manager adds automatic rotation for $0.40 per secret per
month. Parameter Store's standard tier is free.

## The bug worth remembering

The obvious SQL, `CREATE ROLE goodspot; CREATE DATABASE goodspot OWNER
goodspot;`, works in Docker and fails on RDS with *must be able to SET ROLE
"goodspot"*. In Docker you are a superuser. On RDS you aren't, and since
Postgres 16 creating a role no longer lets you act as it. The fix is one
`GRANT`. The test makes a non-superuser on purpose, and I saw it fail without
the `GRANT` before adding it. **A test that runs with more rights than
production can't catch permission bugs.**

## Jargon

- **RDS:** AWS runs the Postgres server, its disk, patches and backups.
- **VPC:** your own private network inside AWS. Every account gets a default one.
- **Subnet:** a slice of a VPC in one data center; "public" if it routes to the internet.
- **Security group:** a firewall on a resource. Denies all inbound traffic until a rule allows it.
- **Availability Zone (AZ):** one or more separate data centers within a region.
- **Multi-AZ:** a standby copy in a second AZ that takes over on failure.
- **Master user:** the admin login RDS creates. Powerful, but not a Postgres superuser.
- **Parameter Store / SecureString:** AWS's key-value configuration store / a value encrypted in it.
- **KMS:** AWS's service for holding encryption keys.
- **CloudShell:** a free Linux terminal in the AWS console, optionally inside your VPC.
- **`sslmode=require` vs `verify-full`:** encrypt only / encrypt and check that the server is who it claims to be.
- **Service container:** a Docker container GitHub Actions runs beside a job.
- **`\gexec`:** psql command that runs the text a query returned as SQL.

## Quiz

<details>
<summary>1. The API can't reach RDS: the connection times out. Where do you look first, and how would the symptom differ if the password were wrong?</summary>

The security group. A blocked packet is dropped silently, so the client waits
and times out. A wrong password means the network works: Postgres answers at
once with "password authentication failed". Timeout = network, instant error =
credentials or database.
</details>

<details>
<summary>2. Why not let the API use the master user? It's one app and one database.</summary>

Because of what a leak would give away. The master can create roles and
databases and change every password. The app's role can only affect its own
database. It costs one short SQL file, run once. The limit to admit: the app's
role owns its tables, so it can still drop them.
</details>

<details>
<summary>3. The data center holding your database goes down. What happens to GoodSpot, and what would you change for a real product?</summary>

Requests that need the database return 503 until the zone recovers; that
handling is from session 7. Restoring a backup in another zone is possible but
manual. For a real product: Multi-AZ, which fails over by itself, longer
backups, and more than one API server. That at least doubles the bill, so it
follows from how much downtime costs you.
</details>
