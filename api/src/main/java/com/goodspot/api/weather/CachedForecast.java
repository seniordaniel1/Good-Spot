package com.goodspot.api.weather;

import java.time.Instant;

/** A weather_location row: where we cached a forecast from, and when. */
record CachedForecast(long locationId, String forecastHourlyUrl, Instant fetchedAt) {
}
