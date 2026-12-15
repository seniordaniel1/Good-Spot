# Session 2 — Courts near a point (bounding box + haversine)

**Status:** done on `agent/v1`, 2026-12-05. The table, seed data and controller
were already on `main` (your commit `f1f80d8`); this session finished
`CourtRepository.findNear`, which was left as a stub.

## What was built

| File | What |
|---|---|
| `court/BoundingBox.java` | Pure function: the lat/lng rectangle guaranteed to contain a circle of `radiusKm`. |
| `court/CourtRepository.java` | `findNear`: box prefilter + haversine distance in one SQL statement via `JdbcClient`. |
| `test/.../BoundingBoxTest.java` | Unit tests: points exactly `radiusKm` away at every 5° bearing are inside the box; pole and antimeridian cases. |
| `api/mvnw` | Marked executable in git (was `100644`). Without this `./mvnw` fails on Linux — i.e. in GitHub Actions in session 9. |

`GET /courts?lat=40.8584&lng=-74.1638&radiusKm=10` now returns all four seeded
courts, nearest first.

## How the query works

Two stages, cheap first:

1. **Bounding box** — `lat BETWEEN :minLat AND :maxLat AND lng BETWEEN :minLng AND :maxLng`.
   Range checks on plain columns can use the `(lat, lng)` B-tree index, so most
   rows are thrown away without computing anything.
   - Latitude: 1° ≈ 111.195 km everywhere → `latDelta = radiusKm / 111.195`.
   - Longitude: 1° = 111.195 km × cos(latitude), shrinking toward the poles.
     We use cos() of the box's **poleward edge** (where degrees are shortest),
     so the box is wide enough at every latitude it covers.
   - If the box reaches a pole or crosses ±180°, it spans all longitudes —
     still correct, just less selective.
2. **Haversine** on the survivors — great-circle distance, then
   `WHERE distance_km <= :radiusKm ORDER BY distance_km, id`.
   - `a = sin²(Δφ/2) + cos φ₁ · cos φ₂ · sin²(Δλ/2)`, `d = 2R · asin(√a)`, R = 6371.0088 km.
   - `LEAST(1, …)` stops floating-point rounding from pushing `asin` past 1,
     which in Postgres is an error, not NaN.
   - A subquery computes `distance_km` once; `WHERE` can't see a `SELECT`
     alias at the same level.
   - `id` breaks ties so the order is stable.

`lit` is read with `rs.getObject("lit", Boolean.class)`, not `getBoolean()` —
`getBoolean()` turns `NULL` into `false`, silently making "unknown lighting"
mean "unlit".

## Decisions (interview framing)

**Box in Java vs. in SQL.** Both work. Java keeps the SQL short and lets the
geometry be unit-tested with no database. The cost is that the query's meaning
is split across two places. → ADR-003 (draft).

**Conservative box vs. exact box.** The exact longitude extent of a circle is
`asin(sin(r/R) / cos φ)`. Dividing by cos() of the poleward edge is slightly
wider and easier to explain. Over-wide only costs a few extra haversine
evaluations; too narrow would silently lose courts. Wrong in the safe direction.

**Antimeridian: span everything vs. two ranges.** Splitting into
`lng >= a OR lng <= b` is the precise fix; spanning all longitudes is one line
and costs nothing for courts in New Jersey. Correctness kept either way.

**Haversine vs. Vincenty / ellipsoid.** Haversine treats Earth as a sphere —
error is up to about 0.5%, i.e. tens of metres at our distances. Irrelevant for
"which court is closer"; Vincenty is iterative and harder to put in SQL.

## Verification — what actually ran here

The cloud environment that built this **cannot reach Maven Central** (blocked by
its network allowlist) and has **no Docker daemon**, so `./mvnw verify`, the
JUnit tests and the Spring app did **not** run. What did run:

- The `findNear` SQL, against a real PostgreSQL 16 with V1 and V2 applied:
  - radius 10 km from Clifton (40.8584, −74.1638) → all 4 courts, nearest
    first: Veterans Memorial 2.78 km, Samuel Nelkin 4.57, Demuro 5.06, Foley 6.68.
  - radius 3 km → only Veterans Memorial.
  - a point with nothing nearby → 0 rows.
  - near-antipodal point → no `asin` range error.
- The SQL's distances matched an independent Java haversine to ~10⁻¹² km.
- `EXPLAIN` (seq scan disabled, since 4 rows otherwise seq-scan) shows
  `Index Scan using court_lat_lng_idx` for the box predicate.
- `BoundingBox` compiled with plain `javac`; a harness with the same checks as
  `BoundingBoxTest` (2,520 boundary points across 7 centres and 5 radii) found 0 misses.

**On your machine:** `docker compose up -d`, then `cd api && ./mvnw verify`
(`contextLoads` needs Postgres). Then try
`curl "http://localhost:8080/courts?lat=40.8584&lng=-74.1638&radiusKm=10"`.

## Jargon

- **Haversine** — formula for great-circle distance between two lat/lng points on a sphere.
- **Great-circle distance** — shortest path along the Earth's surface.
- **Bounding box prefilter** — a cheap rectangular filter that removes most rows before an expensive exact check.
- **B-tree index** — Postgres's default index; serves equality and range (`BETWEEN`) lookups on sorted values.
- **Antimeridian** — the ±180° longitude line, where longitude numbers wrap around.
- **`EXPLAIN`** — shows the plan Postgres will use for a query (index scan vs sequential scan).
- **Sequential scan** — reading every row of the table; Postgres picks it for tiny tables even when an index exists.

## Quiz

<details>
<summary>1. Why not just compute haversine for every row and filter? It's correct.</summary>

It is correct, but it's a function of each row, so no index can help: every
query reads the whole table. The bounding box turns most of the work into
index range lookups, and haversine only runs on the few survivors. At 4 rows
it makes no difference — the payoff is at import scale, which we haven't
measured.
</details>

<details>
<summary>2. Why divide by cos() of the poleward edge instead of the centre latitude?</summary>

Longitude degrees get shorter toward the poles. Using the centre would make
the box slightly too narrow at its poleward edge and could drop a court that is
in range. The box only has to never lose rows, so we size it for the worst
latitude in it.
</details>

<details>
<summary>3. What would break if you used rs.getBoolean("lit")?</summary>

`NULL` would become `false`. Every seeded court has unknown lighting, so the
session-4 daylight signal would treat them all as unlit and predict them empty
after sunset — confidently wrong instead of honestly uncertain.
</details>
