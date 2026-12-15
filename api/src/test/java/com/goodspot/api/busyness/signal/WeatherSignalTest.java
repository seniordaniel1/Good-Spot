package com.goodspot.api.busyness.signal;

import static com.goodspot.api.busyness.signal.SignalFixtures.PROPS;
import static com.goodspot.api.busyness.signal.SignalFixtures.at;
import static com.goodspot.api.busyness.signal.SignalFixtures.court;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.goodspot.api.weather.HourlyWeather;
import com.goodspot.api.weather.WeatherReport;
import com.goodspot.api.weather.WeatherReport.Status;
import com.goodspot.api.weather.WeatherService;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WeatherSignalTest {

    static final String SATURDAY_10AM = "2026-12-12T10:00:00-05:00";
    static final Instant HOUR_START = Instant.parse("2026-12-12T15:00:00Z");

    private WeatherService weather;
    private WeatherSignal signal;

    @BeforeEach
    void setUp() {
        weather = mock(WeatherService.class);
        signal = new WeatherSignal(weather, PROPS);
    }

    static HourlyWeather hour(Integer tempF, Integer windMph, Integer precipPct) {
        return new HourlyWeather(HOUR_START, HOUR_START.plusSeconds(3600), tempF, windMph, precipPct, "Sunny");
    }

    // --- assess(): the pure weather -> busyness mapping ---

    @Test
    void niceHourGetsTheBonus() {
        WeatherSignal.Assessment a = WeatherSignal.assess(hour(70, 5, 10));

        assertThat(a.value()).isEqualTo(WeatherSignal.NICE_BONUS);
        assertThat(a.completeness()).isEqualTo(1.0);
    }

    @Test
    void ordinaryWinterHourIsNeutral() {
        // 55F, light wind, dry: playable, not inviting.
        assertThat(WeatherSignal.assess(hour(55, 5, 10)).value()).isZero();
    }

    @Test
    void windPenaltyScalesBetweenCalmAndUnplayable() {
        // Halfway between 8 and 20 mph is 14 mph -> -0.5.
        assertThat(WeatherSignal.assess(hour(55, 14, 0)).value()).isCloseTo(-0.5, within(1e-9));
        assertThat(WeatherSignal.assess(hour(55, 25, 0)).value()).isEqualTo(-1.0);
    }

    @Test
    void penaltiesAddUpButAreClampedAtMinusOne() {
        WeatherSignal.Assessment a = WeatherSignal.assess(hour(30, 25, 90));

        assertThat(a.value()).isEqualTo(-1.0);
    }

    @Test
    void missingValuesLowerCompletenessInsteadOfReadingAsCalm() {
        WeatherSignal.Assessment a = WeatherSignal.assess(hour(70, null, 10));

        // No nice-weather bonus: we don't know it's calm.
        assertThat(a.value()).isZero();
        assertThat(a.completeness()).isCloseTo(1.0 - WeatherSignal.MISSING_WIND_COST, within(1e-9));
        assertThat(a.detail()).contains("wind unknown");
    }

    @Test
    void temperatureEffectHasAComfortBand() {
        assertThat(WeatherSignal.temperatureEffect(35)).isEqualTo(-1.0);
        assertThat(WeatherSignal.temperatureEffect(70)).isZero();
        assertThat(WeatherSignal.temperatureEffect(100)).isEqualTo(WeatherSignal.MAX_HEAT_PENALTY);
    }

    // --- evaluate(): freshness -> confidence, and the indoor short-circuit ---

    @Test
    void freshForecastHasFullConfidence() {
        forecast(new WeatherReport(Status.FRESH, hour(70, 5, 10), HOUR_START));

        BusynessSignal s = signal.evaluate(at(court(false, null), SATURDAY_10AM));

        assertThat(s.confidence()).isEqualTo(1.0);
        assertThat(s.value()).isEqualTo(WeatherSignal.NICE_BONUS);
    }

    @Test
    void staleForecastHasReducedConfidence() {
        forecast(new WeatherReport(Status.STALE, hour(70, 5, 10), HOUR_START));

        BusynessSignal s = signal.evaluate(at(court(false, null), SATURDAY_10AM));

        assertThat(s.confidence()).isEqualTo(0.6);
        assertThat(s.detail()).contains("stale");
    }

    @Test
    void unavailableWeatherIsZeroConfidenceNotAnError() {
        forecast(new WeatherReport(Status.UNAVAILABLE, null, null));

        BusynessSignal s = signal.evaluate(at(court(false, null), SATURDAY_10AM));

        assertThat(s.confidence()).isZero();
        assertThat(s.value()).isZero();
        assertThat(s.weight()).isEqualTo(0.30);
    }

    @Test
    void indoorCourtNeverCallsNws() {
        BusynessSignal s = signal.evaluate(at(court(true, null), SATURDAY_10AM));

        assertThat(s.value()).isZero();
        assertThat(s.confidence()).isEqualTo(1.0);
        verifyNoInteractions(weather);
    }

    private void forecast(WeatherReport report) {
        when(weather.forecastAt(anyDouble(), anyDouble(), any())).thenReturn(report);
    }
}
