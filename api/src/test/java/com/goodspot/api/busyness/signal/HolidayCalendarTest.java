package com.goodspot.api.busyness.signal;

import static org.assertj.core.api.Assertions.assertThat;

import com.goodspot.api.busyness.signal.HolidayCalendar.Kind;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Expected dates checked against the US federal calendar (and, during
 * session 4, against the Python "holidays" package for 2024-2030).
 */
class HolidayCalendarTest {

    @ParameterizedTest(name = "{0} is {1}")
    @CsvSource(delimiter = '|', value = {
            "2026-01-19 | Martin Luther King Jr. Day | PARTIAL_DAY_OFF",   // 3rd Monday
            "2026-05-25 | Memorial Day               | MAJOR_DAY_OFF",     // last Monday
            "2026-07-04 | Independence Day           | MAJOR_DAY_OFF",     // a Saturday...
            "2026-07-03 | Independence Day (observed)| MAJOR_DAY_OFF",     // ...so observed Friday
            "2026-09-07 | Labor Day                  | MAJOR_DAY_OFF",
            "2026-11-26 | Thanksgiving               | FAMILY",            // 4th Thursday
            "2026-11-27 | Day after Thanksgiving     | MAJOR_DAY_OFF",
            "2026-12-25 | Christmas Day              | FAMILY",
    })
    void findsHolidays(LocalDate date, String name, Kind kind) {
        assertThat(HolidayCalendar.on(date))
                .hasValueSatisfying(h -> {
                    assertThat(h.name()).isEqualTo(name);
                    assertThat(h.kind()).isEqualTo(kind);
                });
    }

    @ParameterizedTest
    @CsvSource({"2026-12-07", "2026-07-05", "2026-11-25", "2026-05-18"})
    void ordinaryDaysAreNotHolidays(LocalDate date) {
        assertThat(HolidayCalendar.on(date)).isEmpty();
    }

    @Test
    void observedAcrossYearBoundary() {
        // New Year's Day 2028 is a Saturday, so the day off is Friday 2027-12-31.
        assertThat(HolidayCalendar.on(LocalDate.of(2027, 12, 31)))
                .hasValueSatisfying(h -> assertThat(h.name()).isEqualTo("New Year's Day (observed)"));
    }

    @Test
    void saturdayHolidayIsObservedFriday() {
        // Juneteenth 2027 is a Saturday.
        assertThat(HolidayCalendar.on(LocalDate.of(2027, 6, 18)))
                .hasValueSatisfying(h -> assertThat(h.name()).isEqualTo("Juneteenth (observed)"));
    }
}
