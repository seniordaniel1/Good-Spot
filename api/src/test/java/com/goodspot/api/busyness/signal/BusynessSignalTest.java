package com.goodspot.api.busyness.signal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

/**
 * The shared reading every signal returns. Its constructor is the one place
 * that guarantees the scorer only ever sees values in range, so the range
 * checks are tested directly.
 */
class BusynessSignalTest {

    @Test
    void contributionIsValueTimesWeightTimesConfidence() {
        // -0.6 * 0.40 * 0.5 = -0.12
        assertThat(new BusynessSignal("daylight", -0.6, 0.40, 0.5, "dark").contribution())
                .isCloseTo(-0.12, within(1e-9));
    }

    @Test
    void unavailableKeepsItsWeightButHasNoConfidenceAndNoPush() {
        BusynessSignal s = BusynessSignal.unavailable("weather", 0.30, "NWS down");

        assertThat(s.weight()).isEqualTo(0.30);
        assertThat(s.confidence()).isZero();
        assertThat(s.value()).isZero();
        assertThat(s.contribution()).isZero();
        assertThat(s.detail()).isEqualTo("NWS down");
    }

    @Test
    void rejectsValueOutsideMinusOneToOne() {
        assertThatThrownBy(() -> new BusynessSignal("x", 1.01, 0.3, 1, ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("value");
        assertThatThrownBy(() -> new BusynessSignal("x", -1.01, 0.3, 1, ""))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsNaNValue() {
        // NaN would silently poison the sum and every score after it.
        assertThatThrownBy(() -> new BusynessSignal("x", Double.NaN, 0.3, 1, ""))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsNegativeOrInfiniteWeight() {
        assertThatThrownBy(() -> new BusynessSignal("x", 0, -0.1, 1, ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("weight");
        assertThatThrownBy(() -> new BusynessSignal("x", 0, Double.POSITIVE_INFINITY, 1, ""))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsConfidenceOutsideZeroToOne() {
        assertThatThrownBy(() -> new BusynessSignal("x", 0, 0.3, 1.5, ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("confidence");
        assertThatThrownBy(() -> new BusynessSignal("x", 0, 0.3, -0.1, ""))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsBlankName() {
        assertThatThrownBy(() -> new BusynessSignal(" ", 0, 0.3, 1, ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("name");
    }
}
