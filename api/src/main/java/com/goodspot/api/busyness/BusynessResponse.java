package com.goodspot.api.busyness;

import com.goodspot.api.busyness.signal.BusynessSignal;
import com.goodspot.api.court.Court;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;

/**
 * JSON body of GET /courts/{id}/busyness. A DTO separate from BusynessScore so
 * the API shape (rounding, field names, local time) can change without
 * touching the model, and vice versa.
 *
 * @param at the requested moment on the courts' local clock, with its offset
 */
public record BusynessResponse(
        long courtId,
        String courtName,
        OffsetDateTime at,
        double score,
        BusynessScore.Level level,
        double confidence,
        List<SignalReading> signals
) {

    /**
     * One signal's reading. contribution = value x weight x confidence: how far
     * it actually moved the score from the neutral 0.5.
     */
    public record SignalReading(String name, double value, double weight, double confidence,
                                double contribution, String detail) {

        static SignalReading of(BusynessSignal s) {
            return new SignalReading(s.name(), round(s.value()), round(s.weight()), round(s.confidence()),
                    round(s.contribution()), s.detail());
        }
    }

    public static BusynessResponse of(Court court, Instant at, ZoneId zone, BusynessScore score) {
        return new BusynessResponse(
                court.id(),
                court.name(),
                at.atZone(zone).toOffsetDateTime(),
                round(score.score()),
                score.level(),
                round(score.confidence()),
                score.signals().stream().map(SignalReading::of).toList());
    }

    /**
     * Three decimal places. The inputs are judgement calls, so more digits
     * would suggest a precision the model doesn't have.
     */
    public static double round(double v) {
        return Math.round(v * 1000) / 1000.0;
    }
}
