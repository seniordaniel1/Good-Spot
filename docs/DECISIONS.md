# Architecture Decisions

One entry per architectural decision, newest at the bottom. Written by Daniel.

Each entry answers four things:

- **Context** — what forced a decision here? What constraint or requirement?
- **Options** — what was actually on the table, including the one a reviewer
  would expect me to pick.
- **Choice** — what I picked.
- **Consequence** — what this costs me later, and what would make me revisit it.

The consequence line is the important one. A decision with no downside listed
means I haven't understood the tradeoff yet.

---

## ADR-001: Single repository for API and web

- **Date:** 2026-10-22
- **Status:** Accepted

**Context**

It's just me working on this. The timeline is four weeks. There is one
deployment target: the API on a single EC2 instance, the Angular build on S3
behind CloudFront. Both halves ship to places I control, on my schedule.

v1's definition of done says the project must run with one command from a
clean clone.

**Options**

- Two repositories, one per stack (`goodspot-api`, `goodspot-web`).
- One repository containing `api/` and `web/`.

**Choice**

One repo. I'm one developer and deployment is simpler working in one
codebase, but the deciding factor is the clean-clone requirement: splitting the
repo won't satisfy it. `docker-compose.yml` can only live in one of the two
repos, so cloning that repo gets you half an application and the one-command
start doesn't exist.

**Consequence**

CI time will increase. GitHub Actions triggers on a push to the repo, not to
a directory, so by default a one-line change in `web/` runs the whole Java test
suite including Testcontainers starting Postgres. Path filters are the fix if it
gets annoying.

<!-- TODO: what the monorepo costs that the split wouldn't. Think about what a
     new contributor sees and has to understand on day one. -->

I'd split when there's a second consumer of the API that I don't control —
another team's service, or something else. At that point the API isn't this web
app's backend any more, it's a product with its own versioning.

---

## ADR-002: JPA vs plain JDBC for data access

- **Date:** 2026-11-02
- **Status:** Accepted

**Context**

<!-- -->

**Options**

- Spring Data JPA / Hibernate.
- Plain JDBC via `JdbcClient` / `JdbcTemplate`.

**Choice**

<!-- JdbcClient. In your own words: what made it decisive? The prompts were
     that the data model has no associations, and that PostgreSQL is a gap you
     are deliberately closing in v1. -->

**Consequence**

<!-- What does this cost? Prompts: every insert and row mapper is hand-written
     and that grows with the schema; there is no free pagination; and JPA is
     what most Spring job descriptions expect, so you will be asked why not.
     Also: the haversine query in session 2 is hand-written SQL either way. -->

---

## ADR-003: Nearby-court search — bounding box in Java, haversine in SQL

- **Date:** 2026-12-05
- **Status:** Proposed — *Drafted by Claude — Daniel to review*

**Context**

- `GET /courts?lat=&lng=&radiusKm=` must return every court within a
  great-circle radius, nearest first.
- No PostGIS (CLAUDE.md constraint): position is two `DOUBLE PRECISION` columns.
- Haversine is a function of each row, so on its own it forces a full table scan.

**Options**

- Haversine only, in SQL — simplest; scans every row.
- Bounding box + haversine, box computed in SQL — one statement; box math
  duplicated as SQL expressions, hard to unit-test.
- Bounding box computed in Java (`BoundingBox`), bound as four parameters;
  haversine in SQL. ← chosen
- Haversine in Java after loading candidates — moves rows over the wire just to
  throw most away, and `ORDER BY`/`LIMIT` can no longer happen in the database.
- PostGIS `ST_DWithin` with a GiST index — ruled out by the constraint.

**Choice**

- Box in Java, haversine in SQL. The box is plain `BETWEEN` ranges the
  `(lat, lng)` index can serve (confirmed with `EXPLAIN`: Index Scan on
  `court_lat_lng_idx`); the box math is a pure function covered by unit tests.
- Box is conservative: longitude extent uses `cos()` of the poleward edge.
- Box reaching a pole or crossing ±180° falls back to all longitudes —
  correct, less selective.

**Consequence**

- With 4 seeded rows Postgres will sequential-scan anyway; the index only pays
  off at OSM-import scale (v2). Nothing has been measured at that scale.
- Antimeridian fallback scans a full latitude band; fine for NJ, wrong choice
  for a global product (split into two ranges instead).
- Revisit if v2 imports courts nationally: measure, then consider PostGIS or a
  geohash column.
- <!-- Daniel: in your own words, why compute the box in Java rather than SQL? -->
