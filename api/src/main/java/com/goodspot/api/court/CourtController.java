package com.goodspot.api.court;

import com.goodspot.api.weather.WeatherReport;
import com.goodspot.api.weather.WeatherService;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Positive;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/courts")
@Validated
public class CourtController {

    /** Refuse absurd radii outright rather than scanning the table for them. */
    private static final String MAX_RADIUS_KM = "100";

    private final CourtRepository courts;
    private final WeatherService weather;
    private final Clock clock;

    CourtController(CourtRepository courts, WeatherService weather, Clock clock) {
        this.courts = courts;
        this.weather = weather;
        this.clock = clock;
    }

    /**
     * Courts near a point.
     *
     * Nothing in range returns 200 with an empty array, not 404. The resource
     * being requested is "the list of courts near here"; that list exists and
     * is empty. 404 would mean the endpoint itself does not exist, which would
     * leave a client unable to tell "no courts" from "wrong URL".
     *
     * Out-of-range coordinates or a non-positive radius are the caller's
     * mistake, so they fail validation and return 400.
     */
    @GetMapping
    public List<NearbyCourt> near(
            @RequestParam @DecimalMin("-90")  @DecimalMax("90")  double lat,
            @RequestParam @DecimalMin("-180") @DecimalMax("180") double lng,
            @RequestParam(defaultValue = "10")
            @Positive @DecimalMax(MAX_RADIUS_KM) double radiusKm
    ) {
        return courts.findNear(lat, lng, radiusKm);
    }

    /**
     * The NWS forecast hour for a court at a time, plus how trustworthy it is.
     *
     * Exists so the weather client can be exercised and inspected on its own
     * before session 4 folds weather into the busyness score.
     *
     * at is ISO-8601 with an offset, e.g. 2026-12-06T18:00:00-05:00. Omitted
     * means now. NWS being down is NOT an error here: the response is still
     * 200, with status STALE or UNAVAILABLE. Unknown court is 404 (session 7
     * replaces this one-off with consistent error handling).
     */
    @GetMapping("/{id}/weather")
    public WeatherReport weather(
            @PathVariable long id,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime at
    ) {
        Court court = courts.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No court with id " + id));
        Instant when = at == null ? clock.instant() : at.toInstant();
        return weather.forecastAt(court.lat(), court.lng(), when);
    }
}
