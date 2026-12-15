package com.goodspot.api.busyness.signal;

import com.goodspot.api.court.Court;
import com.goodspot.api.weather.HourlyWeather;
import com.goodspot.api.weather.WeatherReport;
import com.goodspot.api.weather.WeatherService;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Weather at the court at the requested hour, from the NWS forecast cache.
 *
 * Mostly a NEGATIVE signal: bad weather empties outdoor courts, good weather
 * only nudges them busier. Wind gets the steepest curve because a perforated
 * plastic ball is pushed around by wind long before rain or cold would stop
 * play.
 *
 * Every threshold below is a judgement call based on how the game plays, not
 * a fitted number. They are package-private constants so the tests can name
 * them; if they need tuning per deployment, they move to SignalProperties.
 *
 * Confidence comes from two places:
 *   - the forecast's freshness: FRESH 1, STALE configured (default 0.6),
 *     NOT_COVERED / UNAVAILABLE 0 -- the request still gets a score, with
 *     lower confidence (CLAUDE.md "degrade gracefully");
 *   - missing fields: NWS sometimes omits a value. Unknown is never read as
 *     "calm" or "dry"; it lowers confidence instead.
 *
 * Indoor courts: weather does not apply, and we are certain of that, so the
 * reading is value 0 with confidence 1, and NWS is not called at all.
 */
@Component
public class WeatherSignal implements Signal {

    public static final String NAME = "weather";

    // Wind, sustained mph (NWS's upper figure). Below CALM: no effect.
    // Linear to -1 at UNPLAYABLE.
    static final int WIND_CALM_MPH = 8;
    static final int WIND_UNPLAYABLE_MPH = 20;

    // Chance of precipitation, %. Below DRY: no effect. Linear to -1 at WASHOUT.
    static final int PRECIP_DRY_PCT = 20;
    static final int PRECIP_WASHOUT_PCT = 70;

    // Temperature, F. Comfortable band has no penalty.
    static final int TEMP_FREEZING_F = 35;   // at or below: -1
    static final int TEMP_COOL_F = 50;       // penalty fades to 0 here
    static final int TEMP_WARM_F = 85;       // heat penalty starts here
    static final int TEMP_HOT_F = 100;       // heat penalty maxes out here
    static final double MAX_HEAT_PENALTY = -0.6;  // people still play in heat, early or late

    // A genuinely nice hour pulls people out.
    static final int NICE_MIN_F = 60;
    static final int NICE_MAX_F = 80;
    static final double NICE_BONUS = 0.3;

    // How much each missing field costs in confidence. Wind matters most.
    static final double MISSING_WIND_COST = 0.4;
    static final double MISSING_PRECIP_COST = 0.2;
    static final double MISSING_TEMP_COST = 0.2;

    private final WeatherService weather;
    private final double weight;
    private final double staleConfidence;

    WeatherSignal(WeatherService weather, SignalProperties props) {
        this.weather = weather;
        this.weight = props.weatherWeight();
        this.staleConfidence = props.staleWeatherConfidence();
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
            return new BusynessSignal(NAME, 0, weight, 1.0, "indoor court: weather does not apply");
        }

        WeatherReport report = weather.forecastAt(court.lat(), court.lng(), context.at());
        double freshness = switch (report.status()) {
            case FRESH -> 1.0;
            case STALE -> staleConfidence;
            case NOT_COVERED -> 0.0;
            case UNAVAILABLE -> 0.0;
        };
        if (report.hour() == null) {
            String why = report.status() == WeatherReport.Status.NOT_COVERED
                    ? "no forecast for this hour (past, or beyond the ~6-day forecast)"
                    : "weather unavailable (NWS down and no recent cached forecast)";
            return BusynessSignal.unavailable(NAME, weight, why);
        }

        Assessment a = assess(report.hour());
        String detail = a.detail() + (report.status() == WeatherReport.Status.STALE ? " [stale forecast]" : "");
        return new BusynessSignal(NAME, a.value(), weight, freshness * a.completeness(), detail);
    }

    /** What one forecast hour means for busyness, before freshness is applied. */
    record Assessment(double value, double completeness, String detail) {
    }

    /**
     * Pure function of one forecast hour, so it can be tested without NWS,
     * a database or Spring.
     *
     * Penalties add up (cold AND windy is worse than either) and the total is
     * clamped to [-1, 1].
     */
    static Assessment assess(HourlyWeather hour) {
        Integer wind = hour.windSpeedMph();
        Integer precip = hour.precipitationChancePct();
        Integer temp = hour.temperatureF();

        double value = 0;
        double completeness = 1.0;
        List<String> parts = new ArrayList<>();

        if (wind == null) {
            completeness -= MISSING_WIND_COST;
            parts.add("wind unknown");
        } else {
            value += ramp(wind, WIND_CALM_MPH, WIND_UNPLAYABLE_MPH, 0, -1);
            parts.add("wind " + wind + " mph");
        }

        if (precip == null) {
            completeness -= MISSING_PRECIP_COST;
            parts.add("rain chance unknown");
        } else {
            value += ramp(precip, PRECIP_DRY_PCT, PRECIP_WASHOUT_PCT, 0, -1);
            parts.add(precip + "% rain");
        }

        if (temp == null) {
            completeness -= MISSING_TEMP_COST;
            parts.add("temperature unknown");
        } else {
            value += temperatureEffect(temp);
            parts.add(temp + "F");
        }

        boolean nice = wind != null && wind <= WIND_CALM_MPH
                && precip != null && precip <= PRECIP_DRY_PCT
                && temp != null && temp >= NICE_MIN_F && temp <= NICE_MAX_F;
        if (nice) {
            value += NICE_BONUS;
            parts.add("nice out");
        }

        if (hour.shortForecast() != null && !hour.shortForecast().isBlank()) {
            parts.add(hour.shortForecast());
        }

        return new Assessment(
                BusynessSignal.clamp(value, -1, 1),
                BusynessSignal.clamp(completeness, 0, 1),
                String.join(", ", parts));
    }

    static double temperatureEffect(int tempF) {
        if (tempF <= TEMP_COOL_F) {
            return ramp(tempF, TEMP_FREEZING_F, TEMP_COOL_F, -1, 0);
        }
        if (tempF >= TEMP_WARM_F) {
            return ramp(tempF, TEMP_WARM_F, TEMP_HOT_F, 0, MAX_HEAT_PENALTY);
        }
        return 0;
    }

    /**
     * Straight line from (x0, y0) to (x1, y1), flat outside that range.
     * x0 must be less than x1.
     */
    static double ramp(double x, double x0, double x1, double y0, double y1) {
        if (x <= x0) {
            return y0;
        }
        if (x >= x1) {
            return y1;
        }
        return y0 + (y1 - y0) * (x - x0) / (x1 - x0);
    }
}
