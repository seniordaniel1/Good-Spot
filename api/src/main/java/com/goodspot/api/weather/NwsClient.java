package com.goodspot.api.weather;

import java.net.URI;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Talks to the National Weather Service API (api.weather.gov). Free, no API
 * key, US-only, official -- but it does require a User-Agent and asks clients
 * to be gentle, so every call goes through the rate limiter.
 *
 * Getting an hourly forecast takes two calls:
 *
 *   1. GET /points/{lat},{lng}  -> which ~2.5 km forecast grid cell this
 *      point is in, returned as a ready-made forecastHourly URL.
 *   2. GET that URL             -> ~156 hourly periods.
 *
 * Step 1's answer practically never changes, so WeatherService stores the URL
 * and normally only repeats step 2.
 *
 * Every failure -- network, timeout, HTTP error, refused by the rate limiter,
 * unreadable body -- becomes NwsUnavailableException. This class never decides
 * what to do about a failure; WeatherService does.
 */
@Component
public class NwsClient {

    private final RestClient http;
    private final RateLimiter rateLimiter;
    private final String baseUrl;

    NwsClient(@Qualifier("nwsRestClient") RestClient http,
              @Qualifier("nwsRateLimiter") RateLimiter rateLimiter,
              NwsProperties props) {
        this.http = http;
        this.rateLimiter = rateLimiter;
        this.baseUrl = props.baseUrl();
    }

    /** Step 1: the hourly forecast URL for the grid cell containing this point. */
    public String forecastHourlyUrl(ForecastLocation location) {
        NwsResponses.Points body = call("points " + location, () -> http.get()
                .uri("/points/{lat},{lng}", location.latText(), location.lngText())
                .retrieve()
                .body(NwsResponses.Points.class));

        String url = body == null || body.properties() == null ? null : body.properties().forecastHourly();
        if (url == null || url.isBlank()) {
            // Happens for points outside NWS coverage (outside the US).
            throw new NwsUnavailableException("NWS returned no forecastHourly URL for " + location);
        }
        // We are about to fetch a URL that came from a response body. Only
        // follow it if it points back at NWS -- never let a response steer
        // our server into requesting an arbitrary host.
        if (!url.startsWith(baseUrl + "/")) {
            throw new NwsUnavailableException("Refusing forecast URL outside " + baseUrl + ": " + url);
        }
        return url;
    }

    /** Step 2: the hourly periods at a forecastHourly URL from step 1. */
    public List<HourlyWeather> hourlyForecast(String forecastHourlyUrl) {
        if (!forecastHourlyUrl.startsWith(baseUrl + "/")) {
            throw new NwsUnavailableException("Refusing forecast URL outside " + baseUrl + ": " + forecastHourlyUrl);
        }
        NwsResponses.HourlyForecast body = call("hourly forecast", () -> http.get()
                .uri(URI.create(forecastHourlyUrl))
                .retrieve()
                .body(NwsResponses.HourlyForecast.class));

        if (body == null || body.properties() == null
                || body.properties().periods() == null || body.properties().periods().isEmpty()) {
            throw new NwsUnavailableException("NWS hourly forecast had no periods: " + forecastHourlyUrl);
        }

        List<HourlyWeather> hours = new ArrayList<>(body.properties().periods().size());
        try {
            for (NwsResponses.Period p : body.properties().periods()) {
                hours.add(toHourlyWeather(p));
            }
        } catch (RuntimeException e) {
            // A malformed period means we don't trust this response at all.
            // Better to keep the previous cached forecast than half of a bad one.
            throw new NwsUnavailableException("Unreadable NWS forecast period: " + e.getMessage(), e);
        }
        return hours;
    }

    static HourlyWeather toHourlyWeather(NwsResponses.Period p) {
        return new HourlyWeather(
                OffsetDateTime.parse(p.startTime()).toInstant(),
                OffsetDateTime.parse(p.endTime()).toInstant(),
                fahrenheit(p.temperature(), p.temperatureUnit()),
                WindSpeed.parseMph(p.windSpeed()),
                percent(p.probabilityOfPrecipitation()),
                p.shortForecast());
    }

    private static Integer fahrenheit(Integer temperature, String unit) {
        if (temperature == null) {
            return null;
        }
        if ("C".equalsIgnoreCase(unit)) {
            return (int) Math.round(temperature * 9.0 / 5.0 + 32);
        }
        return "F".equalsIgnoreCase(unit) ? temperature : null;
    }

    private static Integer percent(NwsResponses.QuantitativeValue value) {
        if (value == null || value.value() == null) {
            return null;
        }
        long pct = Math.round(value.value());
        return (int) Math.max(0, Math.min(100, pct));
    }

    private <T> T call(String what, Supplier<T> request) {
        if (!rateLimiter.acquire()) {
            throw new NwsUnavailableException("NWS rate limit: skipped " + what);
        }
        try {
            return request.get();
        } catch (RestClientException e) {
            // Covers non-2xx statuses, I/O errors and timeouts, and bodies
            // Jackson could not read.
            throw new NwsUnavailableException("NWS " + what + " failed: " + e.getMessage(), e);
        }
    }
}
