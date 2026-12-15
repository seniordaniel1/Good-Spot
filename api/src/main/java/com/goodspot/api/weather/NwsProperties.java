package com.goodspot.api.weather;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Everything tunable about talking to NWS, bound from {@code goodspot.nws.*}
 * in application.yml. A record with one constructor, so Spring binds it by
 * constructor and it is immutable afterwards.
 *
 * @param baseUrl            NWS API root. Also the only host we will follow a
 *                           forecast URL to (see NwsClient).
 * @param userAgent          Sent on every request. NWS requires one that
 *                           identifies the app and a way to contact its owner,
 *                           and may block requests without it.
 * @param connectTimeout     Give up opening a connection after this long.
 * @param readTimeout        Give up waiting for a response after this long.
 * @param forecastTtl        Cached forecast younger than this is FRESH and
 *                           served without calling NWS.
 * @param maxStaleness       Cached forecast older than TTL but younger than
 *                           this is served as STALE when NWS is failing. Older
 *                           than this, it is ignored (UNAVAILABLE).
 * @param failureBackoff     After a failed NWS call for a location, don't try
 *                           that location again for this long.
 * @param minRequestInterval Minimum gap between any two NWS requests.
 * @param maxRateLimitWait   Longest a request will queue for its turn before
 *                           giving up and using the cache instead.
 */
@ConfigurationProperties("goodspot.nws")
public record NwsProperties(
        String baseUrl,
        String userAgent,
        Duration connectTimeout,
        Duration readTimeout,
        Duration forecastTtl,
        Duration maxStaleness,
        Duration failureBackoff,
        Duration minRequestInterval,
        Duration maxRateLimitWait
) {

    public NwsProperties {
        requireText(baseUrl, "base-url");
        requireText(userAgent, "user-agent");
        requireSet(connectTimeout, "connect-timeout");
        requireSet(readTimeout, "read-timeout");
        requireSet(forecastTtl, "forecast-ttl");
        requireSet(maxStaleness, "max-staleness");
        requireSet(failureBackoff, "failure-backoff");
        requireSet(minRequestInterval, "min-request-interval");
        requireSet(maxRateLimitWait, "max-rate-limit-wait");
        if (maxStaleness.compareTo(forecastTtl) < 0) {
            throw new IllegalArgumentException("goodspot.nws.max-staleness must be >= forecast-ttl");
        }
        // Normalise so "https://api.weather.gov/" and "https://api.weather.gov" behave the same.
        baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("goodspot.nws." + name + " must be set");
        }
    }

    private static void requireSet(Duration value, String name) {
        if (value == null || value.isNegative()) {
            throw new IllegalArgumentException("goodspot.nws." + name + " must be set and not negative");
        }
    }
}
