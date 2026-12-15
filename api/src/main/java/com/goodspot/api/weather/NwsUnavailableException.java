package com.goodspot.api.weather;

/**
 * NWS could not give us a usable answer: network error, timeout, non-2xx
 * status, rate limiter refused, or a response we could not understand.
 *
 * It never escapes {@link WeatherService}. The service catches it and falls
 * back to cached data or reports weather as UNAVAILABLE, so an NWS outage
 * lowers confidence instead of failing the user's request.
 */
public class NwsUnavailableException extends RuntimeException {

    public NwsUnavailableException(String message) {
        super(message);
    }

    public NwsUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
