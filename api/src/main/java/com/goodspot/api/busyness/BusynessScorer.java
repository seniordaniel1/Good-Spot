package com.goodspot.api.busyness;

import com.goodspot.api.busyness.signal.BusynessSignal;
import java.util.List;

/**
 * Turns a set of signal readings into one busyness score and one confidence.
 * Pure arithmetic: no Spring, no I/O, no knowledge of which signals exist.
 *
 * The model, in one line each:
 *
 *   score      = clamp( 0.5 + sum(value_i * weight_i * confidence_i), 0, 1 )
 *   confidence = sum(weight_i * confidence_i) / sum(weight_i)
 *
 * Read it as: start from "no idea" (0.5, the middle). Each signal pushes the
 * score up or down by at most its weight, scaled by how sure it is about this
 * particular reading. A signal with confidence 0 -- weather when NWS is down --
 * pushes nowhere, so the score falls back on the other signals instead of on
 * a made-up weather value.
 *
 * Confidence is the share of the evidence the model expects that it actually
 * got. 1.0 means every signal reported with full certainty. It is NOT the
 * probability that the score is right: nothing in v1 has been measured
 * against real court occupancy (that is v2 field validation).
 *
 * Why additive and not a weighted average of per-signal busyness estimates:
 * in a weighted average every signal must say "how busy" on its own, so a
 * neutral reading (no holiday, normal weather) still drags the result toward
 * whatever number it picks. Here "no effect" is simply 0. The additive form is
 * also the shape of a linear model, so in v2 the weights can be FITTED from
 * field data (e.g. a logistic regression) instead of chosen by hand.
 */
public final class BusynessScorer {

    static final double NEUTRAL = 0.5;

    private BusynessScorer() {
    }

    public static BusynessScore score(List<BusynessSignal> signals) {
        double push = 0;
        double evidence = 0;
        double possible = 0;
        for (BusynessSignal s : signals) {
            push += s.contribution();
            evidence += s.weight() * s.confidence();
            possible += s.weight();
        }
        double score = Math.max(0, Math.min(1, NEUTRAL + push));
        // No signals, or all weights 0: we know nothing. Score stays neutral.
        double confidence = possible == 0 ? 0 : evidence / possible;
        return new BusynessScore(score, confidence, BusynessScore.Level.of(score), List.copyOf(signals));
    }
}
