package com.goodspot.api.weather;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The cache-or-fetch-or-fall-back decisions, with NWS and the database
 * replaced by Mockito mocks. This tests WeatherService's logic only; the SQL in
 * WeatherCacheRepository gets real-Postgres tests with Testcontainers in
 * session 6.
 *
 * TTL 1h, max staleness 12h, backoff 5m (NwsClientTest.props()).
 */
class WeatherServiceTest {

    static final Instant NOW = Instant.parse("2026-12-06T13:30:00Z");
    static final ForecastLocation LOCATION = ForecastLocation.of(40.8465, -74.1346);
    static final String URL = NwsClientTest.HOURLY_URL;
    static final HourlyWeather HOUR = new HourlyWeather(
            Instant.parse("2026-12-06T13:00:00Z"), Instant.parse("2026-12-06T14:00:00Z"),
            38, 10, 2, "Sunny");

    private NwsClient nws;
    private WeatherCacheRepository cache;
    private MutableClock clock;
    private WeatherService service;

    @BeforeEach
    void setUp() {
        nws = mock(NwsClient.class);
        cache = mock(WeatherCacheRepository.class);
        clock = new MutableClock(NOW);
        service = new WeatherService(nws, cache, clock, NwsClientTest.props());
        when(cache.findHour(anyLong(), any())).thenReturn(Optional.of(HOUR));
    }

    @Test
    void freshCacheIsServedWithoutCallingNws() {
        cached(NOW.minus(Duration.ofMinutes(20)));

        WeatherReport report = service.forecastAt(40.8465, -74.1346, NOW);

        assertThat(report.status()).isEqualTo(WeatherReport.Status.FRESH);
        assertThat(report.hour()).isEqualTo(HOUR);
        verify(nws, never()).hourlyForecast(anyString());
        verify(nws, never()).forecastHourlyUrl(any());
    }

    @Test
    void newLocationLooksUpTheGridThenFetchesAndStores() {
        when(cache.find(LOCATION)).thenReturn(Optional.empty());
        when(nws.forecastHourlyUrl(LOCATION)).thenReturn(URL);
        when(nws.hourlyForecast(URL)).thenReturn(List.of(HOUR));
        when(cache.replace(LOCATION, URL, List.of(HOUR), NOW)).thenReturn(new CachedForecast(7, URL, NOW));

        WeatherReport report = service.forecastAt(40.8465, -74.1346, NOW);

        assertThat(report.status()).isEqualTo(WeatherReport.Status.FRESH);
        assertThat(report.fetchedAt()).isEqualTo(NOW);
        verify(cache).replace(LOCATION, URL, List.of(HOUR), NOW);
    }

    @Test
    void expiredCacheReusesTheKnownGridUrl() {
        cached(NOW.minus(Duration.ofHours(2)));
        when(nws.hourlyForecast(URL)).thenReturn(List.of(HOUR));
        when(cache.replace(LOCATION, URL, List.of(HOUR), NOW)).thenReturn(new CachedForecast(7, URL, NOW));

        WeatherReport report = service.forecastAt(40.8465, -74.1346, NOW);

        assertThat(report.status()).isEqualTo(WeatherReport.Status.FRESH);
        verify(nws, never()).forecastHourlyUrl(any());
        verify(nws).hourlyForecast(URL);
    }

    @Test
    void nwsFailureWithRecentCacheServesStale() {
        Instant fetched = NOW.minus(Duration.ofHours(3));
        cached(fetched);
        when(nws.hourlyForecast(URL)).thenThrow(new NwsUnavailableException("down"));

        WeatherReport report = service.forecastAt(40.8465, -74.1346, NOW);

        assertThat(report.status()).isEqualTo(WeatherReport.Status.STALE);
        assertThat(report.hour()).isEqualTo(HOUR);
        assertThat(report.fetchedAt()).isEqualTo(fetched);
        verify(cache, never()).replace(any(), anyString(), anyList(), any());
    }

    @Test
    void nwsFailureWithNothingCachedIsUnavailableNotAnException() {
        when(cache.find(LOCATION)).thenReturn(Optional.empty());
        when(nws.forecastHourlyUrl(LOCATION)).thenThrow(new NwsUnavailableException("down"));

        WeatherReport report = service.forecastAt(40.8465, -74.1346, NOW);

        assertThat(report.status()).isEqualTo(WeatherReport.Status.UNAVAILABLE);
        assertThat(report.hour()).isNull();
    }

    @Test
    void cacheOlderThanMaxStalenessIsIgnored() {
        cached(NOW.minus(Duration.ofHours(13)));
        when(nws.hourlyForecast(URL)).thenThrow(new NwsUnavailableException("down"));

        WeatherReport report = service.forecastAt(40.8465, -74.1346, NOW);

        assertThat(report.status()).isEqualTo(WeatherReport.Status.UNAVAILABLE);
    }

    @Test
    void afterAFailureTheLocationIsNotRetriedUntilBackoffEnds() {
        cached(NOW.minus(Duration.ofHours(3)));
        when(nws.hourlyForecast(URL)).thenThrow(new NwsUnavailableException("down"));

        service.forecastAt(40.8465, -74.1346, NOW);
        clock.advance(Duration.ofMinutes(4));
        WeatherReport during = service.forecastAt(40.8465, -74.1346, NOW);
        verify(nws, times(1)).hourlyForecast(URL);
        assertThat(during.status()).isEqualTo(WeatherReport.Status.STALE);

        clock.advance(Duration.ofMinutes(2)); // 6 minutes after the failure
        service.forecastAt(40.8465, -74.1346, NOW);
        verify(nws, times(2)).hourlyForecast(URL);
    }

    @Test
    void timeOutsideTheForecastIsNotCovered() {
        cached(NOW.minus(Duration.ofMinutes(20)));
        Instant nextMonth = NOW.plus(Duration.ofDays(30));
        when(cache.findHour(7, nextMonth)).thenReturn(Optional.empty());

        WeatherReport report = service.forecastAt(40.8465, -74.1346, nextMonth);

        assertThat(report.status()).isEqualTo(WeatherReport.Status.NOT_COVERED);
        assertThat(report.hour()).isNull();
    }

    @Test
    void nearbyCoordinatesShareOneCacheEntry() {
        // Both round to 40.8465, -74.1346.
        cached(NOW.minus(Duration.ofMinutes(20)));

        service.forecastAt(40.846538, -74.134649, NOW);
        service.forecastAt(40.84652, -74.13456, NOW);

        verify(cache, times(2)).find(eq(LOCATION));
    }

    private void cached(Instant fetchedAt) {
        when(cache.find(LOCATION)).thenReturn(Optional.of(new CachedForecast(7, URL, fetchedAt)));
    }

    /** A Clock a test can move forward. */
    static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }
    }
}
