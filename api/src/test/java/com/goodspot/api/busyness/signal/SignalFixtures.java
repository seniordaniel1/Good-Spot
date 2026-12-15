package com.goodspot.api.busyness.signal;

import com.goodspot.api.court.Court;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/** Shared test inputs for the signal tests. */
final class SignalFixtures {

    static final ZoneId NJ = ZoneId.of("America/New_York");

    /** Weights are arbitrary but distinct, so a test can tell them apart. */
    static final SignalProperties PROPS = new SignalProperties(NJ, 0.35, 0.30, 0.40, 0.25, 0.6);

    private SignalFixtures() {
    }

    /** Veterans Memorial Park's position, with the lighting and indoor flags under test. */
    static Court court(boolean indoor, Boolean lit) {
        return new Court(1, "Veterans Memorial Park", 40.846538, -74.134649, 4, indoor, lit);
    }

    static Court outdoorUnknownLighting() {
        return court(false, null);
    }

    /** e.g. at("2026-12-07T18:00:00-05:00") */
    static SignalContext at(Court court, String isoWithOffset) {
        OffsetDateTime t = OffsetDateTime.parse(isoWithOffset);
        return new SignalContext(court, t.toInstant(), t.toInstant().atZone(NJ));
    }
}
