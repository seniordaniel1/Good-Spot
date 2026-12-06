package com.goodspot.api.weather;

import java.time.Instant;

/**
 * The answer to "what's the weather at this place at time T", including how
 * much to trust it. Session 4's weather signal turns status into confidence.
 *
 * @param status    see {@link Status}
 * @param hour      the forecast hour containing T; null unless status is
 *                  FRESH or STALE
 * @param fetchedAt when the forecast behind this answer came from NWS; null
 *                  when there is no cached forecast at all
 */
public record WeatherReport(Status status, HourlyWeather hour, Instant fetchedAt) {

    public enum Status {
        /** From a forecast younger than the cache TTL. Full confidence. */
        FRESH,
        /** NWS is failing; answered from an older cached forecast. Lower confidence. */
        STALE,
        /** We have a forecast, but T is outside it (in the past, or beyond ~6.5 days). */
        NOT_COVERED,
        /** No usable forecast: NWS failing and nothing recent enough cached. */
        UNAVAILABLE
    }

    public WeatherReport {
        boolean hasHour = status == Status.FRESH || status == Status.STALE;
        if (hasHour != (hour != null)) {
            throw new IllegalArgumentException("hour must be present exactly when status is FRESH or STALE");
        }
    }

    static WeatherReport unavailable() {
        return new WeatherReport(Status.UNAVAILABLE, null, null);
    }
}
