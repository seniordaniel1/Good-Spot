package com.goodspot.api.ranking;

import com.goodspot.api.busyness.BusynessResponse;
import com.goodspot.api.busyness.BusynessScore;
import com.goodspot.api.court.Court;

/**
 * One entry in GET /courts/best. Flat on purpose: this is what a list screen
 * shows. Per-signal detail stays on GET /courts/{id}/busyness so the list
 * response stays small.
 */
public record BestCourtResponse(
        int rank,
        long courtId,
        String name,
        double lat,
        double lng,
        int courtCount,
        double distanceKm,
        double busyness,
        BusynessScore.Level level,
        double confidence,
        double rankScore
) {

    public static BestCourtResponse of(RankedCourt r) {
        Court c = r.nearby().court();
        return new BestCourtResponse(
                r.rank(),
                c.id(),
                c.name(),
                c.lat(),
                c.lng(),
                c.courtCount(),
                BusynessResponse.round(r.nearby().distanceKm()),
                BusynessResponse.round(r.busyness().score()),
                r.busyness().level(),
                BusynessResponse.round(r.busyness().confidence()),
                BusynessResponse.round(r.rankScore()));
    }
}
