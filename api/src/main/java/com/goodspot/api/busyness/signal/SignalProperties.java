package com.goodspot.api.busyness.signal;

import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Tunables for the signal ensemble, bound from {@code goodspot.signals.*}.
 *
 * Every number here is a judgement call, not a measurement. v1 has no field
 * data to fit them against (that is v2's field validation), which is exactly
 * why they live in configuration and not in code.
 *
 * @param zone                   wall-clock zone the courts are in. Every seeded
 *                               court is in New Jersey; a per-court zone column
 *                               is only needed once courts span time zones.
 * @param dayTimeWeight          weight of the day-of-week / time-of-day signal
 * @param weatherWeight          weight of the weather signal
 * @param daylightWeight         weight of the daylight signal
 * @param holidayWeight          weight of the holiday signal
 * @param staleWeatherConfidence confidence given to a STALE (older, but still
 *                               usable) cached forecast; FRESH is 1
 */
@ConfigurationProperties("goodspot.signals")
public record SignalProperties(
        ZoneId zone,
        double dayTimeWeight,
        double weatherWeight,
        double daylightWeight,
        double holidayWeight,
        double staleWeatherConfidence
) {

    public SignalProperties {
        if (zone == null) {
            throw new IllegalArgumentException("goodspot.signals.zone must be set");
        }
        requireWeight(dayTimeWeight, "day-time-weight");
        requireWeight(weatherWeight, "weather-weight");
        requireWeight(daylightWeight, "daylight-weight");
        requireWeight(holidayWeight, "holiday-weight");
        if (!(staleWeatherConfidence >= 0 && staleWeatherConfidence <= 1)) {
            throw new IllegalArgumentException("goodspot.signals.stale-weather-confidence must be in [0, 1]");
        }
    }

    private static void requireWeight(double w, String name) {
        if (!(w >= 0) || Double.isInfinite(w)) {
            throw new IllegalArgumentException("goodspot.signals." + name + " must be >= 0");
        }
    }
}
