package com.goodspot.api.court;

/**
 * A court plus how far it is from the point that was searched.
 *
 * distanceKm is not stored anywhere -- it only exists relative to the query,
 * which is why it lives here rather than on Court.
 */
public record NearbyCourt(
        Court court,
        double distanceKm
) {
}
