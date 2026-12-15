package com.goodspot.api.court;

/**
 * A lat/lng rectangle that is guaranteed to contain every point within a given
 * great-circle radius of a centre point.
 *
 * It exists for one job: the cheap first stage of {@link CourtRepository#findNear}.
 * Range comparisons on lat and lng can use the (lat, lng) index; haversine
 * cannot. So the box throws away most rows cheaply, and haversine then decides
 * exactly on the few that survive.
 *
 * The box only has to be CONSERVATIVE -- it may include points that are too
 * far away (haversine removes them), but it must never exclude a point that is
 * in range. Every simplification below errs on the side of a bigger box.
 *
 * Pure math with no Spring or database dependency, so it is unit-testable on
 * its own.
 */
public record BoundingBox(double minLat, double maxLat, double minLng, double maxLng) {

    /** Mean Earth radius (IUGG), the same constant the haversine SQL uses. */
    public static final double EARTH_RADIUS_KM = 6371.0088;

    /** Length of one degree of latitude: 2 * pi * R / 360, about 111.2 km everywhere. */
    static final double KM_PER_DEGREE_LAT = 2 * Math.PI * EARTH_RADIUS_KM / 360.0;

    /**
     * Builds the box around (lat, lng).
     *
     * Latitude: a degree of latitude is the same length everywhere, so the
     * north/south extent is simply radiusKm / 111.2.
     *
     * Longitude: meridians converge toward the poles, so a degree of longitude
     * is 111.2 km * cos(latitude) long. We divide by cos() of the box's
     * POLEWARD edge -- the latitude where a degree of longitude is shortest --
     * so the box is wide enough for every latitude it covers.
     *
     * Two cases give up on the longitude filter and span all longitudes
     * (correct, just less selective):
     *   - the box reaches a pole, where every longitude meets;
     *   - the box would cross the antimeridian (+/-180), where a single
     *     BETWEEN range would wrap around and select the wrong side of the
     *     planet. None of our courts are near it; correctness is kept cheaply.
     */
    public static BoundingBox around(double lat, double lng, double radiusKm) {
        if (radiusKm <= 0) {
            throw new IllegalArgumentException("radiusKm must be positive, was " + radiusKm);
        }

        double latDelta = radiusKm / KM_PER_DEGREE_LAT;
        double minLat = lat - latDelta;
        double maxLat = lat + latDelta;

        if (minLat <= -90 || maxLat >= 90) {
            return new BoundingBox(Math.max(minLat, -90), Math.min(maxLat, 90), -180, 180);
        }

        double polewardLat = Math.max(Math.abs(minLat), Math.abs(maxLat));
        double lngDelta = latDelta / Math.cos(Math.toRadians(polewardLat));
        double minLng = lng - lngDelta;
        double maxLng = lng + lngDelta;

        if (minLng < -180 || maxLng > 180) {
            return new BoundingBox(minLat, maxLat, -180, 180);
        }
        return new BoundingBox(minLat, maxLat, minLng, maxLng);
    }

    /** True if (lat, lng) lies inside the box, edges included. */
    public boolean contains(double lat, double lng) {
        return lat >= minLat && lat <= maxLat && lng >= minLng && lng <= maxLng;
    }
}
