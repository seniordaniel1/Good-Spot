package com.goodspot.api.weather;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.goodspot.api.IntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

/**
 * WeatherService with its real Postgres cache; only NWS itself is faked.
 *
 * WeatherServiceTest (session 3) checks the same decisions with an in-memory
 * fake cache. This test checks that the decisions still hold when the cache is
 * the real tables: that what one request writes, the next request reads, and
 * that an NWS outage falls back to what is actually stored.
 *
 * Uses the real clock (the app's Clock bean), so forecast hours are built
 * around "now" rather than fixed dates.
 */
@Transactional
class WeatherServiceIT extends IntegrationTest {

    static final String URL = "https://api.weather.gov/gridpoints/OKX/26,40/forecast/hourly";

    @Autowired
    WeatherService weather;

    @Autowired
    WeatherCacheRepository cache;

    private final Instant hourStart = Instant.now().truncatedTo(ChronoUnit.HOURS);
    private final Instant midHour = hourStart.plus(Duration.ofMinutes(30));

    @Test
    void firstRequestFetchesFromNwsAndTheNextIsServedFromPostgres() {
        double lat = 41.2001;
        double lng = -74.0001;
        when(nws.forecastHourlyUrl(any())).thenReturn(URL);
        when(nws.hourlyForecast(URL)).thenReturn(hoursAroundNow());

        WeatherReport first = weather.forecastAt(lat, lng, midHour);
        WeatherReport second = weather.forecastAt(lat, lng, midHour);

        assertThat(first.status()).isEqualTo(WeatherReport.Status.FRESH);
        assertThat(first.hour().startsAt()).isEqualTo(hourStart);
        assertThat(first.hour().windSpeedMph()).isEqualTo(8);
        // Compare the hour, not the whole report: fetchedAt on the first
        // report comes straight from the Java clock (nanoseconds possible);
        // on the second it has been through Postgres (microseconds).
        assertThat(second.status()).isEqualTo(WeatherReport.Status.FRESH);
        assertThat(second.hour()).isEqualTo(first.hour());
        // One /points lookup and one forecast fetch in total: the second
        // request never reached NWS.
        verify(nws, times(1)).forecastHourlyUrl(any());
        verify(nws, times(1)).hourlyForecast(URL);
        assertThat(cache.find(ForecastLocation.of(lat, lng))).isPresent();
    }

    @Test
    void nwsDownAndNothingCachedIsUnavailableNotAnError() {
        when(nws.forecastHourlyUrl(any())).thenThrow(new NwsUnavailableException("NWS timed out"));

        WeatherReport report = weather.forecastAt(41.2002, -74.0002, midHour);

        assertThat(report.status()).isEqualTo(WeatherReport.Status.UNAVAILABLE);
        assertThat(report.hour()).isNull();
    }

    @Test
    void nwsDownWithAnOlderCachedForecastServesItAsStale() {
        double lat = 41.2003;
        double lng = -74.0003;
        // Two hours old: past the 1h TTL, within the 12h max staleness.
        Instant twoHoursAgo = Instant.now().minus(Duration.ofHours(2)).truncatedTo(ChronoUnit.SECONDS);
        cache.replace(ForecastLocation.of(lat, lng), URL, hoursAroundNow(), twoHoursAgo);
        when(nws.hourlyForecast(URL)).thenThrow(new NwsUnavailableException("NWS returned 503"));

        WeatherReport report = weather.forecastAt(lat, lng, midHour);

        assertThat(report.status()).isEqualTo(WeatherReport.Status.STALE);
        assertThat(report.hour().startsAt()).isEqualTo(hourStart);
        assertThat(report.fetchedAt()).isEqualTo(twoHoursAgo);
        // The refresh reused the stored grid URL: no second /points lookup.
        verify(nws, never()).forecastHourlyUrl(any());
    }

    /** The hour before, the current hour, and the hour after. */
    private List<HourlyWeather> hoursAroundNow() {
        Instant h = hourStart;
        return List.of(
                new HourlyWeather(h.minus(Duration.ofHours(1)), h, 45, 5, 10, "Sunny"),
                new HourlyWeather(h, h.plus(Duration.ofHours(1)), 46, 8, 10, "Sunny"),
                new HourlyWeather(h.plus(Duration.ofHours(1)), h.plus(Duration.ofHours(2)), 47, 9, 10, "Sunny"));
    }
}
