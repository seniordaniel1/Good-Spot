package com.goodspot.api.busyness.signal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Reference times are from the Python "astral" library (an independent
 * implementation) for Veterans Memorial Park, Passaic NJ. The tolerance is 3
 * minutes: both are approximations, and the daylight ramp is an hour wide.
 */
class SunCalculatorTest {

    static final double LAT = 40.846538;
    static final double LNG = -74.134649;
    static final ZoneId NJ = ZoneId.of("America/New_York");
    static final Duration TOLERANCE = Duration.ofMinutes(3);

    @ParameterizedTest(name = "{0}: sunrise {1}, sunset {2}")
    @CsvSource({
            "2026-12-07, 07:07:42, 16:28:16",   // near the earliest sunset of the year
            "2026-06-21, 05:25:21, 20:31:27",   // summer solstice, EDT
            "2026-03-08, 07:19:41, 18:55:25",   // the day clocks spring forward
            "2026-11-01, 06:27:23, 16:52:13"    // the day clocks fall back
    })
    void matchesReferenceTimes(LocalDate date, LocalTime sunrise, LocalTime sunset) {
        SunCalculator.Day day = SunCalculator.on(date, LAT, LNG);

        assertThat(day).isInstanceOf(SunCalculator.Normal.class);
        SunCalculator.Normal normal = (SunCalculator.Normal) day;
        assertThat(normal.sunrise()).isCloseTo(date.atTime(sunrise).atZone(NJ).toInstant(), within());
        assertThat(normal.sunset()).isCloseTo(date.atTime(sunset).atZone(NJ).toInstant(), within());
    }

    @Test
    void sunriseAndSunsetFallOnTheRequestedLocalDate() {
        for (LocalDate d = LocalDate.of(2026, 1, 1); d.getYear() == 2026; d = d.plusDays(1)) {
            SunCalculator.Normal day = (SunCalculator.Normal) SunCalculator.on(d, LAT, LNG);

            assertThat(day.sunrise().atZone(NJ).toLocalDate()).as("sunrise on %s", d).isEqualTo(d);
            assertThat(day.sunset().atZone(NJ).toLocalDate()).as("sunset on %s", d).isEqualTo(d);
            assertThat(day.sunset()).isAfter(day.sunrise());
        }
    }

    @Test
    void polarNightAndPolarDay() {
        // Longyearbyen, Svalbard (78 N): dark all day in December, light all day in June.
        assertThat(SunCalculator.on(LocalDate.of(2026, 12, 21), 78.22, 15.65))
                .isInstanceOf(SunCalculator.AlwaysDown.class);
        assertThat(SunCalculator.on(LocalDate.of(2026, 6, 21), 78.22, 15.65))
                .isInstanceOf(SunCalculator.AlwaysUp.class);
    }

    private static org.assertj.core.data.TemporalUnitOffset within() {
        return org.assertj.core.api.Assertions.within(TOLERANCE.toSeconds(), java.time.temporal.ChronoUnit.SECONDS);
    }
}
