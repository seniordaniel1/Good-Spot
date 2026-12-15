package com.goodspot.api.busyness;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.goodspot.api.busyness.signal.BusynessSignal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The scoring model, pinned down with hand-computed numbers.
 *
 *   score      = clamp(0.5 + sum(value * weight * confidence), 0, 1)
 *   confidence = sum(weight * confidence) / sum(weight)
 *
 * Every expected value below is worked out in the comment next to it, so a
 * failure tells you which part of the formula moved.
 */
class BusynessScorerTest {

    private static final double EPS = 1e-9;

    static BusynessSignal reading(String name, double value, double weight, double confidence) {
        return new BusynessSignal(name, value, weight, confidence, "test");
    }

    @Test
    void noSignalsMeansNeutralScoreAndZeroConfidence() {
        BusynessScore s = BusynessScorer.score(List.of());

        assertThat(s.score()).isEqualTo(BusynessScorer.NEUTRAL);
        assertThat(s.confidence()).isZero();
        assertThat(s.level()).isEqualTo(BusynessScore.Level.MODERATE);
    }

    @Test
    void signalWithNoOpinionLeavesScoreNeutralAtFullConfidence() {
        // "Not a holiday": sure of itself, but sees no reason to move the score.
        BusynessScore s = BusynessScorer.score(List.of(reading("holiday", 0, 0.25, 1)));

        assertThat(s.score()).isEqualTo(0.5);
        assertThat(s.confidence()).isEqualTo(1.0);
    }

    @Test
    void sureSignalPushesByValueTimesWeight() {
        // 0.5 + 1 * 0.35 * 1 = 0.85
        assertThat(BusynessScorer.score(List.of(reading("day-time", 1, 0.35, 1))).score())
                .isCloseTo(0.85, within(EPS));
        // 0.5 - 1 * 0.35 * 1 = 0.15
        assertThat(BusynessScorer.score(List.of(reading("day-time", -1, 0.35, 1))).score())
                .isCloseTo(0.15, within(EPS));
    }

    @Test
    void halfSureSignalPushesHalfAsFarAndHalvesConfidence() {
        // Dark, lighting unknown: 0.5 - 0.6 * 0.40 * 0.5 = 0.38
        BusynessScore s = BusynessScorer.score(List.of(reading("daylight", -0.6, 0.40, 0.5)));

        assertThat(s.score()).isCloseTo(0.38, within(EPS));
        // (0.40 * 0.5) / 0.40 = 0.5
        assertThat(s.confidence()).isCloseTo(0.5, within(EPS));
    }

    @Test
    void pushesFromSeveralSignalsAddUp() {
        BusynessScore s = BusynessScorer.score(List.of(
                reading("day-time", 1, 0.35, 1),      // +0.35
                reading("weather", -0.5, 0.30, 1),    // -0.15
                reading("holiday", 0, 0.25, 1)));     //  0

        // 0.5 + 0.35 - 0.15 = 0.70
        assertThat(s.score()).isCloseTo(0.70, within(EPS));
        assertThat(s.confidence()).isCloseTo(1.0, within(EPS));
        assertThat(s.level()).isEqualTo(BusynessScore.Level.BUSY);
    }

    @Test
    void unavailableSignalAddsNothingButCostsItsShareOfConfidence() {
        BusynessScore s = BusynessScorer.score(List.of(
                reading("day-time", 1, 0.35, 1),
                BusynessSignal.unavailable("weather", 0.30, "NWS down")));

        // The score comes from day-time alone: 0.5 + 0.35 = 0.85
        assertThat(s.score()).isCloseTo(0.85, within(EPS));
        // 0.35 of the 0.65 weight reported: 0.35 / 0.65
        assertThat(s.confidence()).isCloseTo(0.35 / 0.65, within(EPS));
    }

    @Test
    void losingASignalChangesConfidenceNotTheOthersPush() {
        // Graceful degradation in one test: the same evidence, with and
        // without weather, gives the same score. Only confidence moves.
        List<BusynessSignal> others = List.of(
                reading("day-time", 0.8, 0.35, 1),
                reading("daylight", -0.6, 0.40, 0.5),
                reading("holiday", 0, 0.25, 1));
        List<BusynessSignal> withDeadWeather = new ArrayList<>(others);
        withDeadWeather.add(BusynessSignal.unavailable("weather", 0.30, "NWS down"));

        BusynessScore healthy = BusynessScorer.score(others);
        BusynessScore degraded = BusynessScorer.score(withDeadWeather);

        assertThat(degraded.score()).isCloseTo(healthy.score(), within(EPS));
        assertThat(degraded.confidence()).isLessThan(healthy.confidence());
        assertThat(degraded.confidence()).isGreaterThan(0.0);
    }

    @Test
    void scoreIsClampedAtOne() {
        // 0.5 + 0.40 + 0.35 + 0.30 = 1.55 -> 1
        BusynessScore s = BusynessScorer.score(List.of(
                reading("a", 1, 0.40, 1),
                reading("b", 1, 0.35, 1),
                reading("c", 1, 0.30, 1)));

        assertThat(s.score()).isEqualTo(1.0);
        assertThat(s.level()).isEqualTo(BusynessScore.Level.BUSY);
    }

    @Test
    void scoreIsClampedAtZero() {
        // 0.5 - 0.40 - 0.35 = -0.25 -> 0
        BusynessScore s = BusynessScorer.score(List.of(
                reading("a", -1, 0.40, 1),
                reading("b", -1, 0.35, 1)));

        assertThat(s.score()).isEqualTo(0.0);
        assertThat(s.level()).isEqualTo(BusynessScore.Level.QUIET);
    }

    @Test
    void allWeightsZeroGivesZeroConfidenceNotNaN() {
        BusynessScore s = BusynessScorer.score(List.of(reading("a", 1, 0, 1), reading("b", -1, 0, 1)));

        assertThat(s.score()).isEqualTo(0.5);
        assertThat(s.confidence()).isZero();
    }

    @Test
    void orderOfReadingsDoesNotMatter() {
        BusynessSignal a = reading("a", 0.7, 0.35, 1);
        BusynessSignal b = reading("b", -0.4, 0.30, 0.6);
        BusynessSignal c = reading("c", -0.9, 0.40, 0.5);

        BusynessScore forward = BusynessScorer.score(List.of(a, b, c));
        BusynessScore backward = BusynessScorer.score(List.of(c, b, a));

        assertThat(backward.score()).isCloseTo(forward.score(), within(EPS));
        assertThat(backward.confidence()).isCloseTo(forward.confidence(), within(EPS));
    }

    @Test
    void keepsACopyOfEveryReadingSoTheResponseCanExplainItself() {
        List<BusynessSignal> input = new ArrayList<>(List.of(reading("a", 0.5, 0.3, 1)));

        BusynessScore s = BusynessScorer.score(input);
        input.add(reading("b", 1, 1, 1));   // caller changes its list afterwards

        assertThat(s.signals()).hasSize(1);
        assertThat(s.signals().get(0).name()).isEqualTo("a");
    }
}
