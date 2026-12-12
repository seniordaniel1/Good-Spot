package com.goodspot.api.busyness.signal;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import org.springframework.stereotype.Component;

/**
 * The baseline: how busy public courts tend to be at this hour on this kind
 * of day, before weather, light or holidays are considered.
 *
 * The curves below are a hand-written prior, NOT measured data. They encode
 * the common pattern for public pickleball: weekday mornings (retirees and
 * shift workers) and weekday early evenings (after work) are busy, weekday
 * mid-afternoon is quieter, and weekend mornings are the peak of the week.
 * Night is quiet regardless; darkness itself is the daylight signal's job, so
 * these curves describe "if it were light enough to play".
 *
 * Replacing them with observed data is v2 (field validation). Until then the
 * honest claim is "a reasonable prior", nothing stronger.
 *
 * Confidence is always 1: the clock is never unavailable. How much this prior
 * is trusted overall is what its weight expresses.
 */
@Component
public class DayTimeSignal implements Signal {

    public static final String NAME = "dayTime";

    //                        0     1     2     3     4     5     6     7     8     9    10    11
    //                       12    13    14    15    16    17    18    19    20    21    22    23
    static final double[] WEEKDAY = {
            -1.0, -1.0, -1.0, -1.0, -1.0, -1.0, -0.6, -0.2,  0.2,  0.4,  0.4,  0.2,
             0.0, -0.1, -0.1,  0.0,  0.3,  0.6,  0.7,  0.5,  0.0, -0.5, -0.8, -1.0};

    static final double[] WEEKEND = {
            -1.0, -1.0, -1.0, -1.0, -1.0, -1.0, -0.5,  0.0,  0.5,  0.9,  1.0,  0.9,
             0.7,  0.6,  0.6,  0.6,  0.5,  0.4,  0.3,  0.1, -0.2, -0.6, -0.9, -1.0};

    private final double weight;

    DayTimeSignal(SignalProperties props) {
        this.weight = props.dayTimeWeight();
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public double weight() {
        return weight;
    }

    @Override
    public BusynessSignal evaluate(SignalContext context) {
        LocalDateTime local = context.localTime().toLocalDateTime();
        boolean weekend = isWeekend(local.getDayOfWeek());
        double value = valueAt(weekend ? WEEKEND : WEEKDAY, local);
        String detail = "%s %02d:%02d local".formatted(weekend ? "weekend" : "weekday",
                local.getHour(), local.getMinute());
        return new BusynessSignal(NAME, value, weight, 1.0, detail);
    }

    static boolean isWeekend(DayOfWeek day) {
        return day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY;
    }

    /**
     * Linear interpolation between the hourly points, so 17:30 sits halfway
     * between the 17:00 and 18:00 values instead of jumping on the hour.
     * 23:xx interpolates toward the same day's 00:00 value (both are -1), which
     * avoids reaching into the next day's curve.
     */
    static double valueAt(double[] curve, LocalDateTime local) {
        int hour = local.getHour();
        double fraction = (local.getMinute() * 60 + local.getSecond()) / 3600.0;
        double from = curve[hour];
        double to = curve[(hour + 1) % 24];
        return from + (to - from) * fraction;
    }
}
