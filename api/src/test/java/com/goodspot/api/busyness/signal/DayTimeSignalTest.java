package com.goodspot.api.busyness.signal;

import static com.goodspot.api.busyness.signal.SignalFixtures.PROPS;
import static com.goodspot.api.busyness.signal.SignalFixtures.at;
import static com.goodspot.api.busyness.signal.SignalFixtures.outdoorUnknownLighting;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class DayTimeSignalTest {

    private final DayTimeSignal signal = new DayTimeSignal(PROPS);

    @Test
    void weekendMorningIsThePeak() {
        // 2026-12-12 is a Saturday.
        BusynessSignal s = signal.evaluate(at(outdoorUnknownLighting(), "2026-12-12T10:00:00-05:00"));

        assertThat(s.value()).isEqualTo(1.0);
        assertThat(s.weight()).isEqualTo(0.35);
        assertThat(s.confidence()).isEqualTo(1.0);
        assertThat(s.detail()).isEqualTo("weekend 10:00 local");
    }

    @Test
    void weekdayEveningIsBusierThanWeekdayAfternoon() {
        // 2026-12-07 is a Monday.
        double evening = signal.evaluate(at(outdoorUnknownLighting(), "2026-12-07T18:00:00-05:00")).value();
        double afternoon = signal.evaluate(at(outdoorUnknownLighting(), "2026-12-07T14:00:00-05:00")).value();

        assertThat(evening).isGreaterThan(afternoon);
    }

    @Test
    void middleOfTheNightIsTheMinimum() {
        assertThat(signal.evaluate(at(outdoorUnknownLighting(), "2026-12-08T03:00:00-05:00")).value())
                .isEqualTo(-1.0);
    }

    @Test
    void interpolatesBetweenHours() {
        // Weekday 17:00 = 0.6, 18:00 = 0.7, so 17:30 is halfway.
        BusynessSignal s = signal.evaluate(at(outdoorUnknownLighting(), "2026-12-07T17:30:00-05:00"));

        assertThat(s.value()).isCloseTo(0.65, within(1e-9));
    }

    @Test
    void usesTheCourtsLocalClockNotUtc() {
        // 15:00 UTC on a Saturday is 10:00 in New Jersey (EST, UTC-5).
        BusynessSignal s = signal.evaluate(at(outdoorUnknownLighting(), "2026-12-12T15:00:00Z"));

        assertThat(s.detail()).isEqualTo("weekend 10:00 local");
    }

    @Test
    void curvesHaveAValueForEveryHourInRange() {
        assertThat(DayTimeSignal.WEEKDAY).hasSize(24);
        assertThat(DayTimeSignal.WEEKEND).hasSize(24);
        for (double v : DayTimeSignal.WEEKDAY) {
            assertThat(v).isBetween(-1.0, 1.0);
        }
        for (double v : DayTimeSignal.WEEKEND) {
            assertThat(v).isBetween(-1.0, 1.0);
        }
    }
}
