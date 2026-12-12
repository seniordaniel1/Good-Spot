package com.goodspot.api.busyness.signal;

import com.goodspot.api.court.Court;
import java.time.Instant;
import java.time.ZonedDateTime;

/**
 * Everything a signal is given: which court, and when.
 *
 * Both forms of the time are carried because signals need both. Weather and
 * sun position are about an absolute instant; "6pm on a Saturday" and "is it
 * a holiday" are about the wall clock where the court is.
 *
 * @param court     the court being scored
 * @param at        the moment being asked about
 * @param localTime the same moment on the court's local wall clock
 */
public record SignalContext(Court court, Instant at, ZonedDateTime localTime) {

    public SignalContext {
        if (court == null || at == null || localTime == null) {
            throw new IllegalArgumentException("court, at and localTime are required");
        }
        if (!localTime.toInstant().equals(at)) {
            throw new IllegalArgumentException("localTime must be the same instant as at");
        }
    }
}
