-- Cache of National Weather Service hourly forecasts.
--
-- Why a cache at all: NWS asks clients not to hammer it, the forecast only
-- changes about once an hour, and every busyness request (session 4) needs
-- weather for several courts. Without a cache, one page load = several NWS
-- round trips, and an NWS outage = a GoodSpot outage.
--
-- Why in Postgres and not in memory: it survives restarts and redeploys (every
-- deploy in session 16 restarts the container -- an in-memory cache would
-- start cold and burst NWS each time), and it is inspectable with plain SQL.
--
-- Two tables, one row per location plus one row per forecast hour, rather than
-- the raw NWS JSON in a JSONB column: session 4 asks "what is the weather at
-- this place at time T", which is a WHERE clause on a real table.

-- One row per place we have asked NWS about.
--
-- lat/lng are NUMERIC(_, 4), not DOUBLE PRECISION, on purpose:
--   - NWS's /points endpoint accepts at most 4 decimal places (about 11 m) and
--     redirects anything more precise, so 4 dp IS the identity of a location.
--   - This column is matched with "=". Floating-point equality is unreliable
--     (0.1 + 0.2 <> 0.3); NUMERIC stores the exact decimal, so equality works.
CREATE TABLE weather_location (
    id                   BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    lat                  NUMERIC(7, 4) NOT NULL,
    lng                  NUMERIC(8, 4) NOT NULL,

    -- The gridpoint forecast URL NWS's /points lookup returned for this place,
    -- e.g. https://api.weather.gov/gridpoints/OKX/26,40/forecast/hourly.
    -- Kept so a refresh costs one NWS call instead of two.
    forecast_hourly_url  TEXT          NOT NULL,

    -- When the hours below were fetched. Drives freshness: younger than the
    -- TTL is FRESH, older is STALE, much older is ignored entirely.
    fetched_at           TIMESTAMPTZ   NOT NULL,

    CONSTRAINT weather_location_point     UNIQUE (lat, lng),
    CONSTRAINT weather_location_lat_range CHECK (lat BETWEEN  -90 AND  90),
    CONSTRAINT weather_location_lng_range CHECK (lng BETWEEN -180 AND 180)
);

-- One row per forecast hour (NWS returns about 156: six and a half days).
-- Replaced wholesale on every refresh.
--
-- Every measurement is nullable: NWS sometimes omits a value (precipitation
-- chance is null in some periods). Unknown stays unknown rather than becoming
-- a misleading 0.
CREATE TABLE weather_hour (
    location_id               BIGINT      NOT NULL
                              REFERENCES weather_location (id) ON DELETE CASCADE,
    starts_at                 TIMESTAMPTZ NOT NULL,
    ends_at                   TIMESTAMPTZ NOT NULL,
    temperature_f             INTEGER,
    -- Sustained wind. The single most important weather value for pickleball:
    -- a plastic ball with holes is badly affected well before rain is.
    wind_speed_mph            INTEGER,
    precipitation_chance_pct  INTEGER,
    -- NWS's own words ("Mostly Sunny", "Chance Rain Showers"). Display only.
    short_forecast            TEXT,

    -- Also the index for the "hour that contains T" lookup: location_id
    -- equality, then a range on starts_at.
    PRIMARY KEY (location_id, starts_at),
    CONSTRAINT weather_hour_order       CHECK (ends_at > starts_at),
    CONSTRAINT weather_hour_wind        CHECK (wind_speed_mph >= 0),
    CONSTRAINT weather_hour_precip      CHECK (precipitation_chance_pct BETWEEN 0 AND 100)
);
