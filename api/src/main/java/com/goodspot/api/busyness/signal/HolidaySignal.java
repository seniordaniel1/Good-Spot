package com.goodspot.api.busyness.signal;

import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Public holidays: people off work behave like it's a weekend.
 *
 * Not a holiday -> value 0 ("no reason to move the score"), confidence 1: we
 * are sure it is an ordinary day. The direction and size per holiday kind are
 * judgement calls; see HolidayCalendar for how holidays are sorted.
 */
@Component
public class HolidaySignal implements Signal {

    public static final String NAME = "holiday";

    static final double MAJOR_DAY_OFF = 0.8;
    static final double PARTIAL_DAY_OFF = 0.3;
    static final double FAMILY = -0.5;

    private final double weight;

    HolidaySignal(SignalProperties props) {
        this.weight = props.holidayWeight();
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
        Optional<HolidayCalendar.Holiday> holiday = HolidayCalendar.on(context.localTime().toLocalDate());
        if (holiday.isEmpty()) {
            return new BusynessSignal(NAME, 0, weight, 1.0, "not a holiday");
        }
        HolidayCalendar.Holiday h = holiday.get();
        double value = switch (h.kind()) {
            case MAJOR_DAY_OFF -> MAJOR_DAY_OFF;
            case PARTIAL_DAY_OFF -> PARTIAL_DAY_OFF;
            case FAMILY -> FAMILY;
        };
        return new BusynessSignal(NAME, value, weight, 1.0, h.name());
    }
}
