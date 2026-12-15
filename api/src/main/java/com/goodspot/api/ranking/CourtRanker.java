package com.goodspot.api.ranking;

import com.goodspot.api.busyness.BusynessScore;
import com.goodspot.api.court.NearbyCourt;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Orders scored courts from best to worst. Pure arithmetic, no I/O.
 *
 * Each court gets a rank score between 0 and 1, higher is better:
 *
 *   quietness = 1 - busyness
 *   closeness = 1 - distanceKm / radiusKm        (0 at the edge of the search)
 *   rankScore = (wB * quietness + wD * closeness) / (wB + wD)
 *
 * Both inputs are scaled to 0..1 first so the weights compare like with like.
 * Distance is scaled by the SEARCH RADIUS, not by the farthest court found:
 * scaling by the farthest court would make a court's score change when some
 * other court is added or removed, which is confusing and hard to test.
 *
 * Confidence is deliberately not part of the rank score. It already shapes the
 * busyness score (an unsure signal pushes less), and it is returned alongside
 * every result so the client can show it. Penalising it twice would quietly
 * favour courts with well-known lighting over courts that are actually quiet.
 *
 * Ties (equal rank score) go to the closer court, then the lower id, so the
 * order is fully deterministic.
 */
public final class CourtRanker {

    private CourtRanker() {
    }

    /** A court with its busyness, before ranking. */
    public record Candidate(NearbyCourt nearby, BusynessScore busyness) {
    }

    public static List<RankedCourt> rank(List<Candidate> candidates, double radiusKm,
                                         double busynessWeight, double distanceWeight) {
        if (!(radiusKm > 0)) {
            throw new IllegalArgumentException("radiusKm must be positive, was " + radiusKm);
        }
        double totalWeight = busynessWeight + distanceWeight;
        if (!(busynessWeight >= 0) || !(distanceWeight >= 0) || !(totalWeight > 0)) {
            throw new IllegalArgumentException("weights must be >= 0 and not both 0");
        }

        record Scored(Candidate candidate, double rankScore) {
        }

        List<Scored> scored = new ArrayList<>(candidates.size());
        for (Candidate c : candidates) {
            scored.add(new Scored(c, rankScore(c, radiusKm, busynessWeight, distanceWeight, totalWeight)));
        }

        scored.sort(Comparator.comparingDouble(Scored::rankScore).reversed()
                .thenComparingDouble(s -> s.candidate().nearby().distanceKm())
                .thenComparingLong(s -> s.candidate().nearby().court().id()));

        List<RankedCourt> ranked = new ArrayList<>(scored.size());
        for (int i = 0; i < scored.size(); i++) {
            Scored s = scored.get(i);
            ranked.add(new RankedCourt(i + 1, s.candidate().nearby(), s.candidate().busyness(), s.rankScore()));
        }
        return ranked;
    }

    static double rankScore(Candidate c, double radiusKm, double wB, double wD, double total) {
        BusynessScore busyness = c.busyness();
        double quietness = 1 - busyness.score();
        // min(..., 1): a court just outside the radius (rounding) can't go negative.
        double closeness = 1 - Math.min(c.nearby().distanceKm() / radiusKm, 1);
        return (wB * quietness + wD * closeness) / total;
    }
}
