-- One-time setup of a new RDS instance (session 12). Run it once, as the RDS
-- master user, connected to the default `postgres` database:
--
--   \i rds-bootstrap.sql      (or paste it; CloudShell in a VPC can't upload)
--   \password goodspot        (then set the app's password, see docs/AWS.md)
--
-- It gives the API its own role and database, so the app never holds the
-- master password. Tables are NOT created here: Flyway does that when the
-- API first starts.
--
-- Safe to run again. Uses psql features (\gexec), so run it with psql.
-- Tests: scripts/aws/rds-bootstrap.test.sh

-- Postgres has no CREATE ROLE IF NOT EXISTS. Instead, the SELECT returns the
-- statement only when the role is missing, and \gexec runs what was returned.
-- No password here: \password hashes it on your side and nothing is committed.
SELECT 'CREATE ROLE goodspot LOGIN'
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'goodspot') \gexec

-- Needed because the RDS master is not a true superuser. Since Postgres 16,
-- creating a role no longer lets you act as it, and CREATE DATABASE ... OWNER
-- fails with "must be able to SET ROLE". A local superuser never hits this.
GRANT goodspot TO CURRENT_USER;

-- The app role owns its database, so Flyway can create tables in it. Owning
-- one database gives no rights over any other or over the server.
SELECT 'CREATE DATABASE goodspot OWNER goodspot'
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'goodspot') \gexec

-- By default every role on the server may connect to every database.
REVOKE CONNECT, TEMPORARY ON DATABASE goodspot FROM PUBLIC;
