package com.goodspot.api.ranking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.goodspot.api.busyness.BusynessScore;
import com.goodspot.api.court.Court;
import com.goodspot.api.court.NearbyCourt;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Ranking, pinned down with hand-computed numbers.
 *
 *   rankScore = (wB * (1 - busyness) + wD * (1 - min(distanceKm / radiusKm, 1))) / (wB + wD)
 *
 * Production weights are 0.7 busyness / 0.3 distance (ADR-007); most tests
 * use them so the numbers here match what the API does.
 */
class CourtRankerTest {

    private static final double EPS = 1e-9;
    private static final double WB = 0.7;
    private static final double WD = 0.3;

    static CourtRanker.Candidate candidate(long id, double distanceKm, double busyness) {
        return candidate(id, distanceKm, busyness, 1.0);
    }

    static CourtRanker.Candidate candidate(long id, double distanceKm, double busyness, double confidence) {
        Court court = new Court(id, "Court " + id, 40.85, -74.16, 4, false, null);
        BusynessScore score = new BusynessScore(busyness, confidence, BusynessScore.Level.of(busyness), List.of());
        return new CourtRanker.Candidate(new NearbyCourt(court, distanceKm), score);
    }

    static List<Long> ids(List<RankedCourt> ranked) {
        return ranked.stream().map(r -> r.nearby().court().id()).toList();
    }

    @Test
    void quietCourtFartherAwayBeatsPackedCourtNextDoor() {
        // The product's whole point.
        // Packed, 1 km:  0.7 * 0.1 + 0.3 * (1 - 1/15) = 0.07 + 0.28 = 0.35
        // Quiet, 8 km:   0.7 * 0.8 + 0.3 * (1 - 8/15) = 0.56 + 0.14 = 0.70
        List<RankedCourt> ranked = CourtRanker.rank(List.of(
                candidate(1, 1, 0.9),
                candidate(2, 8, 0.2)), 15, WB, WD);

        assertThat(ids(ranked)).containsExactly(2L, 1L);
        assertThat(ranked.get(0).rankScore()).isCloseTo(0.70, within(EPS));
        assertThat(ranked.get(1).rankScore()).isCloseTo(0.35, within(EPS));
    }

    @Test
    void closerCourtWinsWhenBothAreEquallyBusy() {
        List<RankedCourt> ranked = CourtRanker.rank(List.of(
                candidate(1, 9, 0.5),
                candidate(2, 3, 0.5)), 15, WB, WD);

        assertThat(ids(ranked)).containsExactly(2L, 1L);
    }

    @Test
    void rankScoreFollowsTheFormula() {
        // 0.7 * (1 - 0.4) + 0.3 * (1 - 5/10) = 0.42 + 0.15 = 0.57
        RankedCourt r = CourtRanker.rank(List.of(candidate(1, 5, 0.4)), 10, WB, WD).get(0);

        assertThat(r.rankScore()).isCloseTo(0.57, within(EPS));
    }

    @Test
    void onlyTheRatioOfTheWeightsMatters() {
        List<CourtRanker.Candidate> courts = List.of(candidate(1, 5, 0.4), candidate(2, 2, 0.7));

        List<RankedCourt> small = CourtRanker.rank(courts, 10, 0.7, 0.3);
        List<RankedCourt> big = CourtRanker.rank(courts, 10, 7, 3);

        assertThat(ids(big)).isEqualTo(ids(small));
        assertThat(big.get(0).rankScore()).isCloseTo(small.get(0).rankScore(), within(EPS));
        assertThat(big.get(1).rankScore()).isCloseTo(small.get(1).rankScore(), within(EPS));
    }

    @Test
    void distanceOnlyWeightsRankByDistance() {
        List<RankedCourt> ranked = CourtRanker.rank(List.of(
                candidate(1, 7, 0.1),
                candidate(2, 2, 0.9),
                candidate(3, 4, 0.5)), 15, 0, 1);

        assertThat(ids(ranked)).containsExactly(2L, 3L, 1L);
    }

    @Test
    void busynessOnlyWeightsRankByQuietness() {
        List<RankedCourt> ranked = CourtRanker.rank(List.of(
                candidate(1, 7, 0.1),
                candidate(2, 2, 0.9),
                candidate(3, 4, 0.5)), 15, 1, 0);

        assertThat(ids(ranked)).containsExactly(1L, 3L, 2L);
    }

    @Test
    void courtAtTheEdgeOfTheRadiusGetsNoClosenessCredit() {
        // 0.7 * (1 - 0.5) + 0.3 * 0 = 0.35
        RankedCourt r = CourtRanker.rank(List.of(candidate(1, 15, 0.5)), 15, WB, WD).get(0);

        assertThat(r.rankScore()).isCloseTo(0.35, within(EPS));
    }

    @Test
    void courtJustOutsideTheRadiusIsTreatedAsAtTheEdgeNotNegative() {
        // The repository's haversine and the radius can disagree in the last
        // digit; closeness must not go below 0.
        RankedCourt r = CourtRanker.rank(List.of(candidate(1, 15.001, 0.5)), 15, WB, WD).get(0);

        assertThat(r.rankScore()).isCloseTo(0.35, within(EPS));
    }

    @Test
    void aCourtsScoreDoesNotDependOnWhichOtherCourtsWereFound() {
        // Distance is scaled by the search radius, not the farthest result,
        // so adding a far-away court leaves everyone else's score alone.
        double alone = CourtRanker.rank(List.of(candidate(1, 5, 0.4)), 15, WB, WD).get(0).rankScore();
        double withNeighbour = CourtRanker.rank(List.of(candidate(1, 5, 0.4), candidate(2, 14, 0.1)), 15, WB, WD)
                .stream().filter(r -> r.nearby().court().id() == 1).findFirst().orElseThrow().rankScore();

        assertThat(withNeighbour).isCloseTo(alone, within(EPS));
    }

    @Test
    void confidenceDoesNotChangeTheRankScore() {
        // Confidence already shrank the unsure signals' push inside the
        // busyness score; counting it again would favour well-documented
        // courts over quiet ones (see CourtRanker's doc comment).
        List<RankedCourt> ranked = CourtRanker.rank(List.of(
                candidate(1, 5, 0.4, 1.0),
                candidate(2, 5, 0.4, 0.3)), 15, WB, WD);

        assertThat(ranked.get(0).rankScore()).isCloseTo(ranked.get(1).rankScore(), within(EPS));
    }

    @Test
    void equalScoresAndDistancesFallBackToLowerIdSoTheOrderIsStable() {
        List<RankedCourt> ranked = CourtRanker.rank(List.of(
                candidate(9, 5, 0.4),
                candidate(3, 5, 0.4),
                candidate(5, 5, 0.4)), 15, WB, WD);

        assertThat(ids(ranked)).containsExactly(3L, 5L, 9L);
    }

    @Test
    void equalScoresGoToTheCloserCourt() {
        // Busyness-only weights make the scores tie exactly, whatever the distance.
        List<RankedCourt> ranked = CourtRanker.rank(List.of(
                candidate(1, 9, 0.4),
                candidate(2, 3, 0.4)), 15, 1, 0);

        assertThat(ids(ranked)).containsExactly(2L, 1L);
    }

    @Test
    void ranksAreNumberedFromOneInOrder() {
        List<RankedCourt> ranked = CourtRanker.rank(List.of(
                candidate(1, 9, 0.8),
                candidate(2, 3, 0.2),
                candidate(3, 5, 0.5)), 15, WB, WD);

        assertThat(ranked.stream().map(RankedCourt::rank).toList()).containsExactly(1, 2, 3);
        assertThat(ranked.get(0).rankScore()).isGreaterThanOrEqualTo(ranked.get(1).rankScore());
        assertThat(ranked.get(1).rankScore()).isGreaterThanOrEqualTo(ranked.get(2).rankScore());
    }

    @Test
    void keepsEachCourtsBusynessAndDistanceForTheResponse() {
        CourtRanker.Candidate c = candidate(7, 4.2, 0.33);

        RankedCourt r = CourtRanker.rank(List.of(c), 15, WB, WD).get(0);

        assertThat(r.nearby()).isEqualTo(c.nearby());
        assertThat(r.busyness()).isEqualTo(c.busyness());
    }

    @Test
    void noCandidatesGivesAnEmptyRanking() {
        assertThat(CourtRanker.rank(List.of(), 15, WB, WD)).isEmpty();
    }

    @Test
    void rejectsARadiusThatIsNotPositive() {
        assertThatThrownBy(() -> CourtRanker.rank(List.of(), 0, WB, WD))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("radiusKm");
        assertThatThrownBy(() -> CourtRanker.rank(List.of(), Double.NaN, WB, WD))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsNegativeOrAllZeroWeights() {
        assertThatThrownBy(() -> CourtRanker.rank(List.of(), 15, -0.1, 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("weights");
        assertThatThrownBy(() -> CourtRanker.rank(List.of(), 15, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
