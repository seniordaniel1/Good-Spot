package com.goodspot.api.busyness.signal;

import com.goodspot.api.court.Court;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import org.springframework.stereotype.Component;

/**
 * Is there enough light to play? Unlit outdoor courts empty at dusk.
 *
 * Light is modelled as a ramp, not a switch: from 30 minutes before sunset to
 * 30 minutes after it, the penalty grows linearly from nothing to full (and
 * the mirror image around sunrise). Players start leaving as the light goes,
 * and civil twilight still allows some play after the sun is down.
 *
 * How much darkness matters depends on the court:
 *   indoor        -> no effect, certain              (value 0,    confidence 1)
 *   lit = true    -> small effect: lit courts still lose some players at night
 *   lit = false   -> full effect: nobody plays an unlit court in the dark
 *   lit = null    -> UNKNOWN. Halfway between lit and unlit, at confidence 0.5.
 *
 * The unknown case matters now: OpenStreetMap records no lighting for any of
 * the seeded courts, so every one of them is lit = null (see V1/V2). Treating
 * unknown as unlit would write off a lit court after dark; treating it as lit
 * would send people to a dark court. Splitting the difference and admitting
 * the doubt is the honest middle.
 */
@Component
public class DaylightSignal implements Signal {

    public static final String NAME = "daylight";

    static final Duration TWILIGHT_HALF_WIDTH = Duration.ofMinutes(30);
    static final double DARK_UNLIT = -1.0;
    static final double DARK_LIT = -0.2;
    static final double DARK_UNKNOWN = (DARK_UNLIT + DARK_LIT) / 2;
    static final double UNKNOWN_LIGHTING_CONFIDENCE = 0.5;

    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private final double weight;

    DaylightSignal(SignalProperties props) {
        this.weight = props.daylightWeight();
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
        Court court = context.court();
        if (court.indoor()) {
            return new BusynessSignal(NAME, 0, weight, 1.0, "indoor court: daylight does not apply");
        }

        ZoneId zone = context.localTime().getZone();
        LocalDate date = context.localTime().toLocalDate();
        SunCalculator.Day sun = SunCalculator.on(date, court.lat(), court.lng());
        double darkness = darkness(sun, context.at());

        double darkValue;
        double confidence;
        String lighting;
        if (court.lit() == null) {
            darkValue = DARK_UNKNOWN;
            confidence = UNKNOWN_LIGHTING_CONFIDENCE;
            lighting = "lighting unknown";
        } else if (court.lit()) {
            darkValue = DARK_LIT;
            confidence = 1.0;
            lighting = "lit";
        } else {
            darkValue = DARK_UNLIT;
            confidence = 1.0;
            lighting = "unlit";
        }

        if (darkness == 0) {
            // Broad daylight: lighting is irrelevant, so its being unknown
            // costs no confidence.
            return new BusynessSignal(NAME, 0, weight, 1.0, describe(sun, zone, "daylight"));
        }
        String state = darkness >= 1 ? "dark" : "twilight";
        return new BusynessSignal(NAME, darkValue * darkness, weight, confidence,
                describe(sun, zone, state + ", " + lighting));
    }

    /**
     * 0 = full daylight, 1 = full darkness, in between during the twilight
     * ramps around sunrise and sunset.
     */
    static double darkness(SunCalculator.Day sun, Instant at) {
        return switch (sun) {
            case SunCalculator.AlwaysUp up -> 0.0;
            case SunCalculator.AlwaysDown down -> 1.0;
            case SunCalculator.Normal day -> {
                // Positive minutes = after the event.
                double afterSunset = minutesBetween(day.sunset(), at);
                double afterSunrise = minutesBetween(day.sunrise(), at);
                double half = TWILIGHT_HALF_WIDTH.toMinutes();
                // Evening: 0 at sunset-30 -> 1 at sunset+30. Morning: 1 at sunrise-30 -> 0 at sunrise+30.
                double evening = WeatherSignal.ramp(afterSunset, -half, half, 0, 1);
                double morning = WeatherSignal.ramp(afterSunrise, -half, half, 1, 0);
                yield Math.max(evening, morning);
            }
        };
    }

    private static double minutesBetween(Instant from, Instant to) {
        return Duration.between(from, to).toMillis() / 60_000.0;
    }

    private static String describe(SunCalculator.Day sun, ZoneId zone, String state) {
        if (sun instanceof SunCalculator.Normal day) {
            return "%s (sunrise %s, sunset %s)".formatted(state,
                    HH_MM.format(day.sunrise().atZone(zone)), HH_MM.format(day.sunset().atZone(zone)));
        }
        return state;
    }
}
