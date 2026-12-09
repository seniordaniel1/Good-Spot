package com.goodspot.api.weather;

import static org.assertj.core.api.Assertions.assertThat;

import com.goodspot.api.IntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * The weather cache's SQL on real Postgres (session 3's V3 tables).
 *
 * The parts a mock cannot check, and this test does:
 *   - NUMERIC(_, 4) location keys: a point is found again by EXACT equality.
 *   - TIMESTAMPTZ round trips: an Instant written is the Instant read back.
 *   - The upsert: refreshing a location keeps its id and replaces its hours,
 *     with no primary-key clash on (location_id, starts_at).
 *   - The [starts_at, ends_at) lookup: start inclusive, end exclusive.
 *   - NULL measurements stay NULL (unknown wind is not "0 mph").
 *
 * Times are whole seconds because Postgres stores microseconds; an
 * Instant.now() with nanoseconds would not compare equal after a round trip.
 */
@Transactional
class WeatherCacheRepositoryIT extends IntegrationTest {

    static final String URL = "https://api.weather.gov/gridpoints/OKX/26,40/forecast/hourly";
    static final Instant FETCHED = Instant.parse("2026-12-12T14:05:00Z");
    static final Instant T15 = Instant.parse("2026-12-12T15:00:00Z");
    static final Instant T16 = Instant.parse("2026-12-12T16:00:00Z");
    static final Instant T17 = Instant.parse("2026-12-12T17:00:00Z");
    static final Instant T18 = Instant.parse("2026-12-12T18:00:00Z");

    @Autowired
    WeatherCacheRepository cache;

    @Autowired
    JdbcClient jdbc;

    @Test
    void replaceThenFindRoundTripsUrlAndFetchTime() {
        ForecastLocation where = ForecastLocation.of(41.1234, -73.5678);

        CachedForecast written = cache.replace(where, URL, threeHours(), FETCHED);

        assertThat(cache.find(where)).hasValueSatisfying(found -> {
            assertThat(found.locationId()).isEqualTo(written.locationId());
            assertThat(found.forecastHourlyUrl()).isEqualTo(URL);
            assertThat(found.fetchedAt()).isEqualTo(FETCHED);
        });
    }

    @Test
    void locationsThatRoundToTheSameFourDecimalsAreTheSameCacheEntry() {
        // Both round (HALF_UP, 4 dp) to 41.1234, -73.5678. NUMERIC stores that
        // exactly, so "=" in SQL matches; DOUBLE PRECISION equality might not.
        cache.replace(ForecastLocation.of(41.12344, -73.56781), URL, threeHours(), FETCHED);

        assertThat(cache.find(ForecastLocation.of(41.12341, -73.56779))).isPresent();
    }

    @Test
    void unknownLocationIsEmpty() {
        assertThat(cache.find(ForecastLocation.of(-12.3456, 65.4321))).isEmpty();
    }

    @Test
    void refreshingALocationKeepsItsIdAndReplacesEveryHour() {
        ForecastLocation where = ForecastLocation.of(41.1234, -73.5678);
        CachedForecast first = cache.replace(where, URL, threeHours(), FETCHED);

        // The next refresh, an hour later, starting at 16:00 with new numbers.
        // 16:00 and 17:00 exist in both forecasts: without the DELETE first,
        // inserting them again would violate the (location_id, starts_at) key.
        Instant refetched = FETCHED.plus(Duration.ofHours(1));
        List<HourlyWeather> newer = List.of(
                new HourlyWeather(T16, T17, 50, 3, 0, "Sunny"),
                new HourlyWeather(T17, T18, 49, 4, 0, "Sunny"));
        CachedForecast second = cache.replace(where, URL, newer, refetched);

        assertThat(second.locationId()).isEqualTo(first.locationId());
        assertThat(cache.find(where)).hasValueSatisfying(f -> assertThat(f.fetchedAt()).isEqualTo(refetched));
        assertThat(hourCount(first.locationId())).isEqualTo(2);
        // The 15:00 hour belonged only to the old forecast: gone.
        assertThat(cache.findHour(first.locationId(), T15)).isEmpty();
        // 16:00 now has the new forecast's values, not the old ones.
        assertThat(cache.findHour(first.locationId(), T16))
                .hasValueSatisfying(h -> assertThat(h.windSpeedMph()).isEqualTo(3));
    }

    @Test
    void findHourIsStartInclusiveEndExclusive() {
        long id = cache.replace(ForecastLocation.of(41.1234, -73.5678), URL, threeHours(), FETCHED).locationId();

        // Exactly 16:00 belongs to the 16:00-17:00 hour, not 15:00-16:00.
        assertThat(cache.findHour(id, T16)).hasValueSatisfying(h -> assertThat(h.startsAt()).isEqualTo(T16));
        // Anywhere inside an hour finds it.
        assertThat(cache.findHour(id, T15.plusSeconds(59 * 60)))
                .hasValueSatisfying(h -> assertThat(h.startsAt()).isEqualTo(T15));
        // Before the first hour, and at the end of the last one: not covered.
        assertThat(cache.findHour(id, T15.minusSeconds(1))).isEmpty();
        assertThat(cache.findHour(id, T18)).isEmpty();
    }

    @Test
    void hourValuesRoundTripIncludingNulls() {
        long id = cache.replace(ForecastLocation.of(41.1234, -73.5678), URL, threeHours(), FETCHED).locationId();

        assertThat(cache.findHour(id, T15)).hasValue(new HourlyWeather(T15, T16, 41, 12, 20, "Partly Cloudy"));
        // The 17:00 hour was written with every measurement missing.
        assertThat(cache.findHour(id, T17)).hasValue(new HourlyWeather(T17, T18, null, null, null, null));
    }

    private static List<HourlyWeather> threeHours() {
        return List.of(
                new HourlyWeather(T15, T16, 41, 12, 20, "Partly Cloudy"),
                new HourlyWeather(T16, T17, 40, 15, 30, "Chance Rain Showers"),
                new HourlyWeather(T17, T18, null, null, null, null));
    }

    private int hourCount(long locationId) {
        return jdbc.sql("SELECT count(*) FROM weather_hour WHERE location_id = :id")
                .param("id", locationId)
                .query(Integer.class)
                .single();
    }
}
