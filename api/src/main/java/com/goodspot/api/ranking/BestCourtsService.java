package com.goodspot.api.ranking;

import com.goodspot.api.busyness.BusynessService;
import com.goodspot.api.court.CourtRepository;
import com.goodspot.api.court.NearbyCourt;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

/**
 * "Where should I go at time T?" -- find the courts in range, score each one
 * for busyness at T, rank them, and return the top few.
 *
 * Courts are scored one after another. With a handful of seeded courts and a
 * Postgres-cached forecast that is a few milliseconds each; the slow case is
 * a cold weather cache, where each new location costs an NWS round trip. If
 * v2's court import makes this hundreds of courts, the fix is to score in
 * parallel and to group courts by NWS grid cell -- not needed yet, and
 * nothing here has been load-tested.
 */
@Service
@EnableConfigurationProperties(RankingProperties.class)
public class BestCourtsService {

    private final CourtRepository courts;
    private final BusynessService busyness;
    private final RankingProperties props;

    BestCourtsService(CourtRepository courts, BusynessService busyness, RankingProperties props) {
        this.courts = courts;
        this.busyness = busyness;
        this.props = props;
    }

    public List<RankedCourt> best(double lat, double lng, double radiusKm, Instant at, int limit) {
        List<NearbyCourt> nearby = courts.findNear(lat, lng, radiusKm);
        List<CourtRanker.Candidate> candidates = new ArrayList<>(nearby.size());
        for (NearbyCourt n : nearby) {
            candidates.add(new CourtRanker.Candidate(n, busyness.score(n.court(), at)));
        }
        List<RankedCourt> ranked = CourtRanker.rank(candidates, radiusKm,
                props.busynessWeight(), props.distanceWeight());
        return ranked.subList(0, Math.min(limit, ranked.size()));
    }

    public RankingProperties settings() {
        return props;
    }
}
