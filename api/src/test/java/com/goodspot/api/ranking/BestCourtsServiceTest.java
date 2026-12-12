package com.goodspot.api.ranking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.goodspot.api.busyness.BusynessScore;
import com.goodspot.api.busyness.BusynessService;
import com.goodspot.api.court.Court;
import com.goodspot.api.court.CourtRepository;
import com.goodspot.api.court.NearbyCourt;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The glue for GET /courts/best: search, score each court, rank, cut to the
 * limit. The arithmetic is covered by CourtRankerTest; this checks the wiring.
 *
 * The repository and busyness service are mocked here because this is a unit
 * test of the glue. The real repository is tested against real Postgres with
 * Testcontainers in session 6.
 */
class BestCourtsServiceTest {

    static final double LAT = 40.8584;
    static final double LNG = -74.1638;
    static final Instant AT = Instant.parse("2026-12-12T15:00:00Z");
    static final RankingProperties DEFAULTS = new RankingProperties(0.7, 0.3, 15, 100, 10, 50);

    static final Court PACKED_NEARBY = court(1, "Packed Nearby");
    static final Court QUIET_FAR = court(2, "Quiet Far");
    static final Court MIDDLING = court(3, "Middling");

    private CourtRepository courts;
    private BusynessService busyness;

    static Court court(long id, String name) {
        return new Court(id, name, 40.85, -74.16, 4, false, null);
    }

    static BusynessScore score(double s) {
        return new BusynessScore(s, 1.0, BusynessScore.Level.of(s), List.of());
    }

    @BeforeEach
    void setUp() {
        courts = mock(CourtRepository.class);
        busyness = mock(BusynessService.class);
        when(courts.findNear(LAT, LNG, 15)).thenReturn(List.of(
                new NearbyCourt(PACKED_NEARBY, 1),
                new NearbyCourt(QUIET_FAR, 8),
                new NearbyCourt(MIDDLING, 4)));
        when(busyness.score(PACKED_NEARBY, AT)).thenReturn(score(0.9));
        when(busyness.score(QUIET_FAR, AT)).thenReturn(score(0.2));
        when(busyness.score(MIDDLING, AT)).thenReturn(score(0.5));
    }

    static List<Long> ids(List<RankedCourt> ranked) {
        return ranked.stream().map(r -> r.nearby().court().id()).toList();
    }

    @Test
    void scoresEveryCourtInRangeAtTheRequestedTimeAndRanksThem() {
        BestCourtsService service = new BestCourtsService(courts, busyness, DEFAULTS);

        List<RankedCourt> ranked = service.best(LAT, LNG, 15, AT, 10);

        // Quiet Far:     0.7*0.8 + 0.3*(1 - 8/15) = 0.700
        // Middling:      0.7*0.5 + 0.3*(1 - 4/15) = 0.570
        // Packed Nearby: 0.7*0.1 + 0.3*(1 - 1/15) = 0.350
        assertThat(ids(ranked)).containsExactly(2L, 3L, 1L);
        verify(courts).findNear(LAT, LNG, 15);
        verify(busyness).score(PACKED_NEARBY, AT);
        verify(busyness).score(QUIET_FAR, AT);
        verify(busyness).score(MIDDLING, AT);
    }

    @Test
    void returnsOnlyTheTopLimitCourts() {
        BestCourtsService service = new BestCourtsService(courts, busyness, DEFAULTS);

        List<RankedCourt> ranked = service.best(LAT, LNG, 15, AT, 2);

        assertThat(ids(ranked)).containsExactly(2L, 3L);
    }

    @Test
    void limitLargerThanTheResultsReturnsThemAll() {
        BestCourtsService service = new BestCourtsService(courts, busyness, DEFAULTS);

        assertThat(service.best(LAT, LNG, 15, AT, 50)).hasSize(3);
    }

    @Test
    void usesTheConfiguredWeights() {
        // Distance only: the packed court next door now wins.
        RankingProperties distanceOnly = new RankingProperties(0, 1, 15, 100, 10, 50);
        BestCourtsService service = new BestCourtsService(courts, busyness, distanceOnly);

        assertThat(ids(service.best(LAT, LNG, 15, AT, 10))).containsExactly(1L, 3L, 2L);
    }

    @Test
    void noCourtsInRangeGivesAnEmptyListWithoutScoringAnything() {
        when(courts.findNear(LAT, LNG, 2)).thenReturn(List.of());
        BestCourtsService service = new BestCourtsService(courts, busyness, DEFAULTS);

        assertThat(service.best(LAT, LNG, 2, AT, 10)).isEmpty();
        verify(busyness, never()).score(any(), any());
    }
}
