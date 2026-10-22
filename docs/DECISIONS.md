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

<!-- One deploy target, one developer, a four-week timeline, and a stated goal
     that a clean clone runs with one command. Fill in why that framing matters. -->

**Options**

- Two repositories, one per stack (`goodspot-api`, `goodspot-web`).
- One repository containing `api/` and `web/`.

**Choice**

<!-- Monorepo. Write the reasoning in your own words — the version you'd say
     out loud in an interview, not a restatement of the bullets. -->

**Consequence**

<!-- What does this cost? Think about: CI runtime as the repo grows, what
     happens if the web app ever needs its own release cadence, and what you'd
     have to do to split it later. -->

---

## ADR-002: JPA vs plain JDBC for data access

- **Date:** TBD
- **Status:** Proposed (decide in session 1)

**Context**

<!-- -->

**Options**

- Spring Data JPA / Hibernate.
- Plain JDBC via `JdbcClient` / `JdbcTemplate`.

**Choice**

<!-- -->

**Consequence**

<!-- Consider: the haversine query in session 2 is hand-written SQL either way. -->
