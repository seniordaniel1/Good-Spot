-- Courts and their FIXED attributes only.
--
-- Busyness is deliberately absent from this table. It is not a property of a
-- court, it is a property of a court at a requested time, and it is computed
-- from the signal ensemble on each request (session 4). A stored busyness
-- column would be correct for at most one hour of the week.
--
-- No PostGIS: position is two plain numbers, which is also exactly what the
-- haversine formula consumes.

CREATE TABLE court (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name        TEXT             NOT NULL,
    lat         DOUBLE PRECISION NOT NULL,
    lng         DOUBLE PRECISION NOT NULL,

    -- How many playable courts at this site. Strongly predictive: two courts
    -- and twelve courts behave nothing alike at the same crowd level.
    court_count INTEGER          NOT NULL,

    -- Wind and rain dominate the weather signal and are irrelevant indoors.
    indoor      BOOLEAN          NOT NULL DEFAULT FALSE,

    -- NULLABLE ON PURPOSE. NULL means "unknown", not "unlit". OpenStreetMap
    -- records no lighting for any of the seeded courts, and guessing false
    -- would make the daylight signal write off lit courts after sunset.
    -- Session 4 treats unknown as reduced confidence rather than a value.
    lit         BOOLEAN,

    CONSTRAINT court_lat_range       CHECK (lat BETWEEN  -90 AND  90),
    CONSTRAINT court_lng_range       CHECK (lng BETWEEN -180 AND 180),
    CONSTRAINT court_count_positive  CHECK (court_count > 0)
);

-- Supports the bounding-box prefilter in GET /courts: the cheap lat/lng range
-- comparisons can use this index, so haversine only runs on rows that survive.
-- Composite (lat, lng) rather than two indexes: Postgres can use the leading
-- column alone, and a lat range is the more selective of the two here.
CREATE INDEX court_lat_lng_idx ON court (lat, lng);
