package com.goodspot.api.ranking;

import com.goodspot.api.busyness.BusynessScore;
import com.goodspot.api.court.NearbyCourt;

/**
 * One court's place in a ranking.
 *
 * @param rank       1 = best
 * @param nearby     the court and its distance from the search point
 * @param busyness   its busyness score at the requested time
 * @param rankScore  0 to 1, higher is better; the number the ranking sorted on
 */
public record RankedCourt(int rank, NearbyCourt nearby, BusynessScore busyness, double rankScore) {
}
