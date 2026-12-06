package com.goodspot.api.weather;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * "What's the weather at this place at time T?" -- answered from the Postgres
 * cache when it is fresh, from NWS when it isn't, and from older cached data
 * when NWS is failing.
 *
 * The rule this class exists to enforce: an NWS problem NEVER fails the
 * caller. Every outcome is a WeatherReport whose status says how much to trust
 * it. The decision path:
 *
 *   cached and younger than TTL ............ FRESH, no NWS call
 *   missing or older than TTL .............. call NWS, then FRESH
 *     NWS fails, cache younger than maxStale  STALE
 *     NWS fails, nothing usable cached ...... UNAVAILABLE
 *   T outside the forecast's hours ......... NOT_COVERED
 *
 * After a failure, the location is left alone for failureBackoff, so a dead
 * NWS costs one timeout per location per few minutes, not one per request.
 */
@Service
public class WeatherService {

    private static final Logger log = LoggerFactory.getLogger(WeatherService.class);

    private final NwsClient nws;
    private final WeatherCacheRepository cache;
    private final Clock clock;
    private final Duration ttl;
    private final Duration maxStaleness;
    private final Duration failureBackoff;

    // In memory on purpose: it only has to survive minutes, and losing it on
    // restart just means one extra NWS attempt. Bounded by the number of
    // distinct court locations, which is small.
    private final Map<ForecastLocation, Instant> retryNotBefore = new ConcurrentHashMap<>();

    WeatherService(NwsClient nws, WeatherCacheRepository cache, Clock clock, NwsProperties props) {
        this.nws = nws;
        this.cache = cache;
        this.clock = clock;
        this.ttl = props.forecastTtl();
        this.maxStaleness = props.maxStaleness();
        this.failureBackoff = props.failureBackoff();
    }

    public WeatherReport forecastAt(double lat, double lng, Instant at) {
        ForecastLocation location = ForecastLocation.of(lat, lng);
        Instant now = clock.instant();
        Optional<CachedForecast> cached = cache.find(location);

        if (needsRefresh(cached, now) && !inBackoff(location, now)) {
            try {
                cached = Optional.of(refresh(location, cached));
                retryNotBefore.remove(location);
            } catch (NwsUnavailableException e) {
                retryNotBefore.put(location, now.plus(failureBackoff));
                // WARN, not ERROR: this is an expected, handled condition.
                log.warn("NWS unavailable for {}; using cache if possible. Cause: {}", location, e.getMessage());
            }
        }
        return report(cached, at, now);
    }

    private boolean needsRefresh(Optional<CachedForecast> cached, Instant now) {
        return cached.isEmpty() || age(cached.get(), now).compareTo(ttl) > 0;
    }

    private boolean inBackoff(ForecastLocation location, Instant now) {
        Instant notBefore = retryNotBefore.get(location);
        return notBefore != null && now.isBefore(notBefore);
    }

    private CachedForecast refresh(ForecastLocation location, Optional<CachedForecast> cached) {
        // Reuse the grid URL we already know; only new locations need /points.
        String url = cached.map(CachedForecast::forecastHourlyUrl)
                .orElseGet(() -> nws.forecastHourlyUrl(location));
        var hours = nws.hourlyForecast(url);
        // Stamp with the time the data ARRIVED, not when the request started.
        return cache.replace(location, url, hours, clock.instant());
    }

    private WeatherReport report(Optional<CachedForecast> cached, Instant at, Instant now) {
        if (cached.isEmpty()) {
            return WeatherReport.unavailable();
        }
        CachedForecast forecast = cached.get();
        Duration age = age(forecast, now);
        if (age.compareTo(maxStaleness) > 0) {
            // A days-old forecast is worse than admitting we don't know.
            return WeatherReport.unavailable();
        }
        WeatherReport.Status status = age.compareTo(ttl) <= 0
                ? WeatherReport.Status.FRESH
                : WeatherReport.Status.STALE;

        return cache.findHour(forecast.locationId(), at)
                .map(hour -> new WeatherReport(status, hour, forecast.fetchedAt()))
                .orElseGet(() -> new WeatherReport(WeatherReport.Status.NOT_COVERED, null, forecast.fetchedAt()));
    }

    private static Duration age(CachedForecast forecast, Instant now) {
        return Duration.between(forecast.fetchedAt(), now);
    }
}
