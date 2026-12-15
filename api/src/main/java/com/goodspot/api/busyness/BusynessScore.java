package com.goodspot.api.busyness;

import com.goodspot.api.busyness.signal.BusynessSignal;
import java.util.List;

/**
 * The scored result for one court at one time.
 *
 * @param score      0 (empty) to 1 (packed). A RELATIVE crowd level, not a
 *                   head count and not a probability.
 * @param confidence 0 to 1: how much of the expected evidence was available.
 *                   See {@link BusynessScorer}.
 * @param level      the score in words, for people
 * @param signals    every reading that went into it, so a client (or Daniel
 *                   in an interview) can see WHY a court scored as it did
 */
public record BusynessScore(double score, double confidence, Level level, List<BusynessSignal> signals) {

    public enum Level {
        QUIET, MODERATE, BUSY;

        // Thirds of the range. Presentation only; ranking uses the number.
        static final double MODERATE_FROM = 0.35;
        static final double BUSY_FROM = 0.65;

        public static Level of(double score) {
            if (score >= BUSY_FROM) {
                return BUSY;
            }
            return score >= MODERATE_FROM ? MODERATE : QUIET;
        }
    }
}
