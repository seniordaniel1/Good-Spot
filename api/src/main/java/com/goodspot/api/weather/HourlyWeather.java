package com.goodspot.api.weather;

import java.time.Instant;

/**
 * One forecast hour for one place, normalised from NWS's format.
 *
 * Measurements are boxed (Integer) because each may be missing, and missing
 * must stay distinguishable from 0. A null wind speed is "unknown", which the
 * weather signal in session 4 turns into lower confidence; a 0 would be
 * "perfectly calm", which would make it predict a crowd.
 *
 * Times are Instants (a point on the UTC timeline). NWS sends local times with
 * an offset ("2026-12-06T18:00:00-05:00"); converting once at the edge means
 * nothing downstream has to think about time zones or daylight saving.
 */
public record HourlyWeather(
        Instant startsAt,
        Instant endsAt,
        Integer temperatureF,
        Integer windSpeedMph,
        Integer precipitationChancePct,
        String shortForecast
) {

    public HourlyWeather {
        if (startsAt == null || endsAt == null || !endsAt.isAfter(startsAt)) {
            throw new IllegalArgumentException("Bad forecast period: " + startsAt + " to " + endsAt);
        }
    }

    public boolean covers(Instant at) {
        return !at.isBefore(startsAt) && at.isBefore(endsAt);
    }
}
