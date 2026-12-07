package com.goodspot.api.busyness.signal;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Month;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * US public holidays as fixed rules, so the list never needs updating and
 * never calls anything external.
 *
 * Why rules and not a list of dates in a file: "the fourth Thursday of
 * November" is true every year; a dated list silently stops working on
 * January 1st of the year nobody updated it.
 *
 * The list is the 11 US federal holidays plus the day after Thanksgiving
 * (not federal, but widely a day off). Each is sorted into a KIND, because
 * holidays don't all push the same way:
 *
 *   MAJOR_DAY_OFF   most employers closed, people free and out -> busier.
 *                   Memorial Day, Independence Day, Labor Day, day after
 *                   Thanksgiving.
 *   PARTIAL_DAY_OFF government, banks and many schools closed, most private
 *                   employers open -> somewhat busier. MLK Day, Presidents'
 *                   Day, Juneteenth, Columbus Day, Veterans Day.
 *   FAMILY          most people off but at home with family -> quieter.
 *                   New Year's Day, Thanksgiving, Christmas.
 *
 * That sorting is a judgement call about behaviour, not a measurement.
 *
 * Observed dates: when a fixed-date holiday falls on Saturday, the federal
 * day off is the Friday before; on Sunday, the Monday after. People are free
 * on BOTH the actual date (a weekend anyway) and the observed weekday, so both
 * count as holidays here.
 */
public final class HolidayCalendar {

    public enum Kind { MAJOR_DAY_OFF, PARTIAL_DAY_OFF, FAMILY }

    public record Holiday(LocalDate date, String name, Kind kind) {
    }

    private HolidayCalendar() {
    }

    /** The holiday on this date, if any. */
    public static Optional<Holiday> on(LocalDate date) {
        // Observed dates can cross a year boundary: New Year's Day 2028 is a
        // Saturday, so it is observed Friday 2027-12-31. Check both years.
        for (int year = date.getYear(); year <= date.getYear() + 1; year++) {
            for (Holiday h : forYear(year)) {
                if (h.date().equals(date)) {
                    return Optional.of(h);
                }
            }
        }
        return Optional.empty();
    }

    /** Every holiday date for a year, including observed weekdays. */
    public static List<Holiday> forYear(int year) {
        List<Holiday> days = new ArrayList<>();
        fixed(days, LocalDate.of(year, Month.JANUARY, 1), "New Year's Day", Kind.FAMILY);
        days.add(new Holiday(nth(year, Month.JANUARY, DayOfWeek.MONDAY, 3), "Martin Luther King Jr. Day", Kind.PARTIAL_DAY_OFF));
        days.add(new Holiday(nth(year, Month.FEBRUARY, DayOfWeek.MONDAY, 3), "Presidents' Day", Kind.PARTIAL_DAY_OFF));
        days.add(new Holiday(last(year, Month.MAY, DayOfWeek.MONDAY), "Memorial Day", Kind.MAJOR_DAY_OFF));
        fixed(days, LocalDate.of(year, Month.JUNE, 19), "Juneteenth", Kind.PARTIAL_DAY_OFF);
        fixed(days, LocalDate.of(year, Month.JULY, 4), "Independence Day", Kind.MAJOR_DAY_OFF);
        days.add(new Holiday(nth(year, Month.SEPTEMBER, DayOfWeek.MONDAY, 1), "Labor Day", Kind.MAJOR_DAY_OFF));
        days.add(new Holiday(nth(year, Month.OCTOBER, DayOfWeek.MONDAY, 2), "Columbus Day", Kind.PARTIAL_DAY_OFF));
        fixed(days, LocalDate.of(year, Month.NOVEMBER, 11), "Veterans Day", Kind.PARTIAL_DAY_OFF);
        LocalDate thanksgiving = nth(year, Month.NOVEMBER, DayOfWeek.THURSDAY, 4);
        days.add(new Holiday(thanksgiving, "Thanksgiving", Kind.FAMILY));
        days.add(new Holiday(thanksgiving.plusDays(1), "Day after Thanksgiving", Kind.MAJOR_DAY_OFF));
        fixed(days, LocalDate.of(year, Month.DECEMBER, 25), "Christmas Day", Kind.FAMILY);
        return days;
    }

    /** Adds a fixed-date holiday and, if it falls on a weekend, its observed weekday. */
    private static void fixed(List<Holiday> days, LocalDate date, String name, Kind kind) {
        days.add(new Holiday(date, name, kind));
        LocalDate observed = switch (date.getDayOfWeek()) {
            case SATURDAY -> date.minusDays(1);
            case SUNDAY -> date.plusDays(1);
            default -> null;
        };
        if (observed != null) {
            days.add(new Holiday(observed, name + " (observed)", kind));
        }
    }

    private static LocalDate nth(int year, Month month, DayOfWeek day, int n) {
        return LocalDate.of(year, month, 1).with(TemporalAdjusters.dayOfWeekInMonth(n, day));
    }

    private static LocalDate last(int year, Month month, DayOfWeek day) {
        return LocalDate.of(year, month, 1).with(TemporalAdjusters.lastInMonth(day));
    }
}
