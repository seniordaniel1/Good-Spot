package com.goodspot.api.weather;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads and writes the weather_location / weather_hour cache (V3 migration).
 *
 * Times are bound as OffsetDateTime in UTC, which the Postgres JDBC driver maps
 * to TIMESTAMPTZ natively. (The driver does not accept java.time.Instant as a
 * parameter, so converting at this boundary is required, not cosmetic.)
 */
@Repository
public class WeatherCacheRepository {

    private final JdbcClient jdbc;

    WeatherCacheRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<CachedForecast> find(ForecastLocation location) {
        return jdbc.sql("""
                        SELECT id, forecast_hourly_url, fetched_at
                        FROM weather_location
                        WHERE lat = :lat AND lng = :lng
                        """)
                .param("lat", location.lat())
                .param("lng", location.lng())
                .query((rs, rowNum) -> new CachedForecast(
                        rs.getLong("id"),
                        rs.getString("forecast_hourly_url"),
                        rs.getObject("fetched_at", OffsetDateTime.class).toInstant()))
                .optional();
    }

    /**
     * Replaces the cached forecast for a location with a freshly fetched one,
     * all or nothing.
     *
     * One transaction, so a reader never sees a half-written forecast, and a
     * failure halfway leaves the previous forecast intact.
     *
     * The upsert runs FIRST on purpose. INSERT ... ON CONFLICT DO UPDATE locks
     * the location row until commit, so two requests refreshing the same place
     * at once are serialised: the second waits, then deletes the first one's
     * hours and writes its own. Without that, both could insert the same
     * (location_id, starts_at) and one would fail on the primary key.
     */
    @Transactional
    public CachedForecast replace(ForecastLocation location, String forecastHourlyUrl,
                                  List<HourlyWeather> hours, Instant fetchedAt) {
        long locationId = jdbc.sql("""
                        INSERT INTO weather_location (lat, lng, forecast_hourly_url, fetched_at)
                        VALUES (:lat, :lng, :url, :fetchedAt)
                        ON CONFLICT (lat, lng) DO UPDATE
                            SET forecast_hourly_url = EXCLUDED.forecast_hourly_url,
                                fetched_at          = EXCLUDED.fetched_at
                        RETURNING id
                        """)
                .param("lat", location.lat())
                .param("lng", location.lng())
                .param("url", forecastHourlyUrl)
                .param("fetchedAt", utc(fetchedAt))
                .query(Long.class)
                .single();

        jdbc.sql("DELETE FROM weather_hour WHERE location_id = :id")
                .param("id", locationId)
                .update();

        // ~156 single-row inserts per refresh, at most once an hour per
        // location. A JDBC batch would be faster; at this volume clarity wins.
        for (HourlyWeather h : hours) {
            jdbc.sql("""
                            INSERT INTO weather_hour (location_id, starts_at, ends_at, temperature_f,
                                                      wind_speed_mph, precipitation_chance_pct, short_forecast)
                            VALUES (:id, :startsAt, :endsAt, :temp, :wind, :precip, :summary)
                            """)
                    .param("id", locationId)
                    .param("startsAt", utc(h.startsAt()))
                    .param("endsAt", utc(h.endsAt()))
                    .param("temp", h.temperatureF())
                    .param("wind", h.windSpeedMph())
                    .param("precip", h.precipitationChancePct())
                    .param("summary", h.shortForecast())
                    .update();
        }
        return new CachedForecast(locationId, forecastHourlyUrl, fetchedAt);
    }

    /** The cached hour whose [starts_at, ends_at) range contains {@code at}, if any. */
    public Optional<HourlyWeather> findHour(long locationId, Instant at) {
        return jdbc.sql("""
                        SELECT starts_at, ends_at, temperature_f, wind_speed_mph,
                               precipitation_chance_pct, short_forecast
                        FROM weather_hour
                        WHERE location_id = :id
                          AND starts_at <= :at
                          AND ends_at   >  :at
                        """)
                .param("id", locationId)
                .param("at", utc(at))
                .query((rs, rowNum) -> new HourlyWeather(
                        rs.getObject("starts_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("ends_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("temperature_f", Integer.class),
                        rs.getObject("wind_speed_mph", Integer.class),
                        rs.getObject("precipitation_chance_pct", Integer.class),
                        rs.getString("short_forecast")))
                .optional();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
