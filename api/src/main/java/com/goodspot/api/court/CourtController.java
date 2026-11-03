package com.goodspot.api.court;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Positive;
import java.util.List;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/courts")
@Validated
public class CourtController {

    /** Refuse absurd radii outright rather than scanning the table for them. */
    private static final String MAX_RADIUS_KM = "100";

    private final CourtRepository courts;

    CourtController(CourtRepository courts) {
        this.courts = courts;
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
}
