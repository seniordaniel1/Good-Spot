package com.goodspot.api.busyness;

import com.goodspot.api.court.Court;
import com.goodspot.api.court.CourtRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class BusynessController {

    private final CourtRepository courts;
    private final BusynessService busyness;
    private final Clock clock;

    BusynessController(CourtRepository courts, BusynessService busyness, Clock clock) {
        this.courts = courts;
        this.busyness = busyness;
        this.clock = clock;
    }

    /**
     * Predicted busyness of one court at one time, with every signal reading
     * that produced it.
     *
     * at is ISO-8601 with an offset, e.g. 2026-12-08T18:00:00-05:00; omitted
     * means now. A failing data source (NWS down) is NOT an error: the answer
     * is still 200 with lower confidence. Unknown court is 404 (session 7
     * replaces this one-off with consistent error handling).
     */
    @GetMapping("/courts/{id}/busyness")
    public BusynessResponse busyness(
            @PathVariable long id,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime at
    ) {
        Court court = courts.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No court with id " + id));
        Instant when = at == null ? clock.instant() : at.toInstant();
        return BusynessResponse.of(court, when, busyness.zone(), busyness.score(court, when));
    }
}
