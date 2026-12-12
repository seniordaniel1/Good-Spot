package com.goodspot.api.busyness.signal;

import static com.goodspot.api.busyness.signal.SignalFixtures.PROPS;
import static com.goodspot.api.busyness.signal.SignalFixtures.at;
import static com.goodspot.api.busyness.signal.SignalFixtures.outdoorUnknownLighting;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HolidaySignalTest {

    private final HolidaySignal signal = new HolidaySignal(PROPS);

    @Test
    void ordinaryDayIsNeutralAndCertain() {
        BusynessSignal s = signal.evaluate(at(outdoorUnknownLighting(), "2026-12-07T18:00:00-05:00"));

        assertThat(s.value()).isZero();
        assertThat(s.confidence()).isEqualTo(1.0);
        assertThat(s.weight()).isEqualTo(0.25);
    }

    @Test
    void dayOffHolidayPushesBusier() {
        BusynessSignal s = signal.evaluate(at(outdoorUnknownLighting(), "2026-09-07T10:00:00-04:00"));

        assertThat(s.value()).isEqualTo(HolidaySignal.MAJOR_DAY_OFF);
        assertThat(s.detail()).isEqualTo("Labor Day");
    }

    @Test
    void familyHolidayPushesQuieter() {
        BusynessSignal s = signal.evaluate(at(outdoorUnknownLighting(), "2026-12-25T11:00:00-05:00"));

        assertThat(s.value()).isEqualTo(HolidaySignal.FAMILY).isNegative();
    }

    @Test
    void holidayIsJudgedOnTheLocalDate() {
        // 03:00 UTC on Dec 26 is still 22:00 on Christmas Day in New Jersey.
        BusynessSignal s = signal.evaluate(at(outdoorUnknownLighting(), "2026-12-26T03:00:00Z"));

        assertThat(s.detail()).isEqualTo("Christmas Day");
    }
}
