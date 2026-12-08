package com.goodspot.api.busyness;

import static org.assertj.core.api.Assertions.assertThat;

import com.goodspot.api.busyness.BusynessScore.Level;
import org.junit.jupiter.api.Test;

/** The words shown for a score. Boundaries are inclusive at the bottom of each band. */
class BusynessScoreLevelTest {

    @Test
    void bottomOfRangeIsQuiet() {
        assertThat(Level.of(0.0)).isEqualTo(Level.QUIET);
        assertThat(Level.of(0.3499)).isEqualTo(Level.QUIET);
    }

    @Test
    void moderateStartsExactlyAtItsThreshold() {
        assertThat(Level.of(Level.MODERATE_FROM)).isEqualTo(Level.MODERATE);
        assertThat(Level.of(0.6499)).isEqualTo(Level.MODERATE);
    }

    @Test
    void busyStartsExactlyAtItsThreshold() {
        assertThat(Level.of(Level.BUSY_FROM)).isEqualTo(Level.BUSY);
        assertThat(Level.of(1.0)).isEqualTo(Level.BUSY);
    }

    @Test
    void neutralScoreReadsAsModerate() {
        // "We know nothing" should not be shown as quiet or busy.
        assertThat(Level.of(BusynessScorer.NEUTRAL)).isEqualTo(Level.MODERATE);
    }
}
