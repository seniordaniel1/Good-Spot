package com.goodspot.api.court;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

/**
 * Plain unit tests -- no Spring context, no database. The one property that
 * matters is "never loses a row": every point exactly radiusKm away, in every
 * direction, must be inside the box.
 */
class BoundingBoxTest {

    private static final double CLIFTON_LAT = 40.8584;
    private static final double CLIFTON_LNG = -74.1638;

    @ParameterizedTest(name = "centre ({0}, {1}), radius {2} km")
    @CsvSource({
            "40.8584, -74.1638,   0.1",   // Clifton, tiny radius
            "40.8584, -74.1638,  10",     // Clifton, default radius
            "40.8584, -74.1638, 100",     // Clifton, max radius the API allows
            "0,        0,        50",     // equator
            "60,      10,       100",     // high latitude: longitude degrees are short
            "-45,    170,       100",     // southern hemisphere, near the antimeridian
            "89.95,    0,        10",     // box reaches the North Pole
            "0,      179.99,     10",     // box crosses the antimeridian
    })
    void containsEveryPointOnTheCircle(double lat, double lng, double radiusKm) {
        BoundingBox box = BoundingBox.around(lat, lng, radiusKm);

        for (int bearing = 0; bearing < 360; bearing += 5) {
            // A hair inside the radius so the test checks the box, not rounding.
            double[] p = destination(lat, lng, bearing, radiusKm * 0.999999);
            assertThat(box.contains(p[0], p[1]))
                    .as("point at bearing %d deg, (%f, %f), should be inside %s", bearing, p[0], p[1], box)
                    .isTrue();
        }
    }

    @Test
    void latitudeExtentIsRadiusOverKmPerDegree() {
        BoundingBox box = BoundingBox.around(CLIFTON_LAT, CLIFTON_LNG, 10);

        // 10 km / 111.195 km per degree = 0.0899 degrees each way.
        assertThat(box.maxLat() - CLIFTON_LAT).isCloseTo(10 / BoundingBox.KM_PER_DEGREE_LAT, within(1e-12));
        assertThat(CLIFTON_LAT - box.minLat()).isCloseTo(10 / BoundingBox.KM_PER_DEGREE_LAT, within(1e-12));
    }

    @Test
    void longitudeExtentIsWiderThanLatitudeAwayFromTheEquator() {
        BoundingBox box = BoundingBox.around(CLIFTON_LAT, CLIFTON_LNG, 10);

        double latSpan = box.maxLat() - box.minLat();
        double lngSpan = box.maxLng() - box.minLng();
        // At ~41 deg N a degree of longitude is ~75% of a degree of latitude,
        // so the same distance needs ~1.33x as many degrees.
        assertThat(lngSpan).isGreaterThan(latSpan * 1.3);
    }

    @Test
    void boxReachingAPoleSpansAllLongitudes() {
        BoundingBox box = BoundingBox.around(89.95, 0, 10);

        assertThat(box.maxLat()).isEqualTo(90);
        assertThat(box.minLng()).isEqualTo(-180);
        assertThat(box.maxLng()).isEqualTo(180);
    }

    @Test
    void boxCrossingTheAntimeridianSpansAllLongitudes() {
        BoundingBox box = BoundingBox.around(0, 179.99, 10);

        assertThat(box.minLng()).isEqualTo(-180);
        assertThat(box.maxLng()).isEqualTo(180);
    }

    @Test
    void rejectsNonPositiveRadius() {
        assertThatThrownBy(() -> BoundingBox.around(CLIFTON_LAT, CLIFTON_LNG, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /**
     * The point reached by travelling distanceKm from (lat, lng) on an initial
     * compass bearing -- the standard spherical "destination point" formula.
     * Longitude is normalised to [-180, 180].
     */
    private static double[] destination(double lat, double lng, double bearingDeg, double distanceKm) {
        double angular = distanceKm / BoundingBox.EARTH_RADIUS_KM;
        double phi1 = Math.toRadians(lat);
        double lambda1 = Math.toRadians(lng);
        double theta = Math.toRadians(bearingDeg);

        double phi2 = Math.asin(Math.sin(phi1) * Math.cos(angular)
                + Math.cos(phi1) * Math.sin(angular) * Math.cos(theta));
        double lambda2 = lambda1 + Math.atan2(
                Math.sin(theta) * Math.sin(angular) * Math.cos(phi1),
                Math.cos(angular) - Math.sin(phi1) * Math.sin(phi2));

        double lngDeg = Math.toDegrees(lambda2);
        if (lngDeg > 180) lngDeg -= 360;
        if (lngDeg < -180) lngDeg += 360;
        return new double[] {Math.toDegrees(phi2), lngDeg};
    }
}
