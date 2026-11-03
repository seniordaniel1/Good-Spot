-- Seed data so a clean clone has courts without any external call.
--
-- Source: OpenStreetMap, queried 2026-11-03 via the Overpass API for
--   nwr["sport"="pickleball"](around:12000, 40.8584, -74.1638)
-- Coordinates are the centroid of the mapped court polygons at each site.
--
-- court_count is the number of court polygons MAPPED IN OSM at that site, not
-- an authoritative count. OSM is volunteer-maintained and may be incomplete.
--
-- lit is NULL everywhere because OSM records no lighting for any of these.
-- That is honest missing data, not a default. See V1 for why it matters.
--
-- indoor is false: all four are open pitches inside public parks.
--
-- Separate migration from V1 on purpose -- schema and seed data change for
-- different reasons and should be revertible independently.

-- Municipality per site, from OSM admin_level=8 boundaries. Demuro Park's
-- lookup timed out and is left unstated rather than guessed.
INSERT INTO court (name, lat, lng, court_count, indoor, lit) VALUES
    ('Veterans Memorial Park',     40.846538, -74.134649, 4, FALSE, NULL),  -- Passaic, NJ
    ('Samuel Nelkin County Park',  40.847668, -74.111333, 1, FALSE, NULL),  -- Wallington, NJ
    ('Demuro Park',                40.813647, -74.174534, 3, FALSE, NULL),
    ('Foley Field',                40.801986, -74.191088, 4, FALSE, NULL);  -- Bloomfield, NJ
