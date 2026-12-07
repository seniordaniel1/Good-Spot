package com.goodspot.api.ranking;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Validated
public class BestCourtsController {

    private final BestCourtsService best;
    private final Clock clock;

    BestCourtsController(BestCourtsService best, Clock clock) {
        this.best = best;
        this.clock = clock;
    }

    /**
     * The product's core question: where should I go at time T?
     *
     * Courts within radiusKm of (lat, lng), best first, where "best" blends
     * quiet and close using the weights in goodspot.ranking. radiusKm and
     * limit default from configuration, so their limits are checked here
     * rather than in annotations (annotation values must be compile-time
     * constants). No courts in range is 200 with an empty list.
     */
    @GetMapping("/courts/best")
    public List<BestCourtResponse> best(
            @RequestParam @DecimalMin("-90")  @DecimalMax("90")  double lat,
            @RequestParam @DecimalMin("-180") @DecimalMax("180") double lng,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime at,
            @RequestParam(required = false) Double radiusKm,
            @RequestParam(required = false) Integer limit
    ) {
        RankingProperties settings = best.settings();
        double radius = radiusKm == null ? settings.defaultRadiusKm() : radiusKm;
        if (!(radius > 0) || radius > settings.maxRadiusKm()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "radiusKm must be > 0 and <= " + settings.maxRadiusKm());
        }
        int max = limit == null ? settings.defaultLimit() : limit;
        if (max < 1 || max > settings.maxLimit()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "limit must be between 1 and " + settings.maxLimit());
        }
        Instant when = at == null ? clock.instant() : at.toInstant();
        return best.best(lat, lng, radius, when, max).stream()
                .map(BestCourtResponse::of)
                .toList();
    }
}
