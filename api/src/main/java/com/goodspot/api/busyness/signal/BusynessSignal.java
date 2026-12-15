package com.goodspot.api.busyness.signal;

/**
 * One signal's opinion about how busy a court will be, in a shape every
 * signal shares so the scorer never needs to know which signal produced it.
 *
 * @param name       stable identifier, e.g. "weather". Shown in API responses.
 * @param value      direction and strength of the push, from -1 (strongly
 *                   quieter than neutral) to +1 (strongly busier). 0 means
 *                   "this signal sees no reason to move the score".
 * @param weight     how much this KIND of signal is trusted in general -- the
 *                   most it can move the score. Comes from configuration, not
 *                   from the signal's own logic.
 * @param confidence how much THIS PARTICULAR reading is trusted, 0 to 1.
 *                   A fresh forecast is 1, a stale one less, a failed lookup 0.
 * @param detail     one human-readable line explaining the value, for the API
 *                   response and for debugging. Never parsed.
 */
public record BusynessSignal(String name, double value, double weight, double confidence, String detail) {

    public BusynessSignal {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name is required");
        }
        if (!(value >= -1 && value <= 1)) {          // also rejects NaN
            throw new IllegalArgumentException(name + ": value must be in [-1, 1], was " + value);
        }
        if (!(weight >= 0) || Double.isInfinite(weight)) {
            throw new IllegalArgumentException(name + ": weight must be >= 0, was " + weight);
        }
        if (!(confidence >= 0 && confidence <= 1)) {
            throw new IllegalArgumentException(name + ": confidence must be in [0, 1], was " + confidence);
        }
    }

    /**
     * A signal that could not be computed. Contributes nothing to the score
     * (confidence 0) but keeps its weight, so the overall confidence drops by
     * exactly the share of evidence that went missing.
     */
    public static BusynessSignal unavailable(String name, double weight, String why) {
        return new BusynessSignal(name, 0, weight, 0, why);
    }

    /** value x weight x confidence: how far this signal actually moves the score. */
    public double contribution() {
        return value * weight * confidence;
    }

    /** Clamp helper shared by the signal implementations. */
    static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }
}
