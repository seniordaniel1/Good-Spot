package com.goodspot.api.busyness.signal;

import static com.goodspot.api.busyness.signal.SignalFixtures.PROPS;
import static com.goodspot.api.busyness.signal.SignalFixtures.at;
import static com.goodspot.api.busyness.signal.SignalFixtures.court;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/**
 * Sunset at Veterans Memorial Park on 2026-12-07 is about 16:28 EST
 * (see SunCalculatorTest), so 13:00 is day and 18:00 is fully dark.
 */
class DaylightSignalTest {

    private final DaylightSignal signal = new DaylightSignal(PROPS);

    static final String NOON = "2026-12-07T13:00:00-05:00";
    static final String EVENING = "2026-12-07T18:00:00-05:00";

    @Test
    void daylightHasNoEffectWhateverTheLighting() {
        for (Boolean lit : new Boolean[] {true, false, null}) {
            BusynessSignal s = signal.evaluate(at(court(false, lit), NOON));

            assertThat(s.value()).as("lit=%s", lit).isZero();
            assertThat(s.confidence()).as("lit=%s", lit).isEqualTo(1.0);
        }
    }

    @Test
    void darkUnlitCourtGetsTheFullPenalty() {
        BusynessSignal s = signal.evaluate(at(court(false, false), EVENING));

        assertThat(s.value()).isEqualTo(-1.0);
        assertThat(s.confidence()).isEqualTo(1.0);
    }

    @Test
    void darkLitCourtGetsASmallPenalty() {
        BusynessSignal s = signal.evaluate(at(court(false, true), EVENING));

        assertThat(s.value()).isEqualTo(DaylightSignal.DARK_LIT);
        assertThat(s.confidence()).isEqualTo(1.0);
    }

    @Test
    void unknownLightingSplitsTheDifferenceWithLowerConfidence() {
        BusynessSignal s = signal.evaluate(at(court(false, null), EVENING));

        assertThat(s.value()).isCloseTo(-0.6, within(1e-9));
        assertThat(s.confidence()).isEqualTo(0.5);
        assertThat(s.detail()).contains("lighting unknown");
    }

    @Test
    void indoorCourtsIgnoreDarkness() {
        BusynessSignal s = signal.evaluate(at(court(true, false), EVENING));

        assertThat(s.value()).isZero();
        assertThat(s.confidence()).isEqualTo(1.0);
    }

    @Test
    void darknessRampsAcrossTwilight() {
        Instant sunrise = Instant.parse("2026-12-07T12:00:00Z");
        Instant sunset = Instant.parse("2026-12-07T21:30:00Z");
        SunCalculator.Day day = new SunCalculator.Normal(sunrise, sunset);

        assertThat(DaylightSignal.darkness(day, sunset.minusSeconds(31 * 60))).isZero();
        assertThat(DaylightSignal.darkness(day, sunset)).isCloseTo(0.5, within(1e-9));
        assertThat(DaylightSignal.darkness(day, sunset.plusSeconds(30 * 60))).isEqualTo(1.0);
        assertThat(DaylightSignal.darkness(day, sunrise)).isCloseTo(0.5, within(1e-9));
        assertThat(DaylightSignal.darkness(day, sunrise.minusSeconds(3600))).isEqualTo(1.0);
        assertThat(DaylightSignal.darkness(day, Instant.parse("2026-12-07T17:00:00Z"))).isZero();
    }

    @Test
    void polarCases() {
        Instant any = Instant.parse("2026-12-07T17:00:00Z");

        assertThat(DaylightSignal.darkness(new SunCalculator.AlwaysUp(), any)).isZero();
        assertThat(DaylightSignal.darkness(new SunCalculator.AlwaysDown(), any)).isEqualTo(1.0);
    }
}
