package com.goodspot.api.weather;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** The small pure pieces of the weather package. */
class WindSpeedAndLocationTest {

    @ParameterizedTest(name = "\"{0}\" -> {1}")
    @CsvSource({
            "'10 mph',        10",
            "'0 mph',          0",
            "'5 to 15 mph',   15",
            "'15 to 5 mph',   15",
            "'  20 MPH ',     20",
    })
    void windSpeedTakesTheHighestNumber(String text, int expected) {
        assertThat(WindSpeed.parseMph(text)).isEqualTo(expected);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  ", "Calm", "10 km/h", "mph"})
    void unreadableWindIsUnknownNotCalm(String text) {
        assertThat(WindSpeed.parseMph(text)).isNull();
    }

    @Test
    void locationRoundsToFourDecimalPlaces() {
        ForecastLocation loc = ForecastLocation.of(40.846538, -74.134649);

        assertThat(loc.latText()).isEqualTo("40.8465");
        assertThat(loc.lngText()).isEqualTo("-74.1346");
    }

    @Test
    void locationRoundsHalfUpOnTheDecimalValueWritten() {
        // 40.84655 is not exactly representable as a double; rounding must
        // still go up, as written.
        assertThat(ForecastLocation.of(40.84655, 0).latText()).isEqualTo("40.8466");
    }

    @Test
    void locationTextHasNoTrailingZerosOrExponent() {
        ForecastLocation loc = ForecastLocation.of(40.8, -74.0);

        assertThat(loc.toString()).isEqualTo("40.8,-74");
        assertThat(ForecastLocation.of(0.00001, 0).latText()).isEqualTo("0");
    }

    @Test
    void equalAfterRoundingMeansEqualKeys() {
        assertThat(ForecastLocation.of(40.846538, -74.134649))
                .isEqualTo(ForecastLocation.of(40.84652, -74.13455))
                .hasSameHashCodeAs(ForecastLocation.of(40.84652, -74.13455));
    }

    @Test
    void rejectsImpossibleCoordinates() {
        assertThatThrownBy(() -> ForecastLocation.of(91, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ForecastLocation.of(0, Double.NaN)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void hourCoversItsStartButNotItsEnd() {
        HourlyWeather h = new HourlyWeather(
                Instant.parse("2026-12-06T13:00:00Z"), Instant.parse("2026-12-06T14:00:00Z"),
                null, null, null, null);

        assertThat(h.covers(Instant.parse("2026-12-06T13:00:00Z"))).isTrue();
        assertThat(h.covers(Instant.parse("2026-12-06T13:59:59Z"))).isTrue();
        assertThat(h.covers(Instant.parse("2026-12-06T14:00:00Z"))).isFalse();
    }
}
