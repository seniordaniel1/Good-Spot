package com.goodspot.api.court;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.goodspot.api.IntegrationTest;
import java.sql.Types;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * The nearby-court query (bounding box + haversine, session 2) running as real
 * SQL on real Postgres.
 *
 * BoundingBoxTest already checks the box math in Java. What only this test can
 * check is everything that happens in the database: the SQL's haversine
 * formula, the box and the radius filter working TOGETHER, the ordering, and
 * the NULL handling of the row mapper.
 *
 * Expected distances were computed independently with a Python haversine
 * (same Earth radius, 6371.0088 km) and agree with the SQL to 6 decimals.
 * Places far from New Jersey (Italy, the Arctic, the Pacific) are used for
 * inserted courts so the four seeded courts never get in the way.
 *
 * @Transactional: every inserted court is rolled back after its test.
 */
@Transactional
class CourtRepositoryIT extends IntegrationTest {

    /** Roughly the centre of Clifton, NJ -- the seed data's search point. */
    static final double CLIFTON_LAT = 40.8584;
    static final double CLIFTON_LNG = -74.1638;

    /** Metres-level agreement is plenty; the seed coordinates are only that precise. */
    static final double KM_TOLERANCE = 0.001;

    @Autowired
    CourtRepository courts;

    @Autowired
    JdbcClient jdbc;

    @Test
    void findsAllSeededCourtsNearestFirstWithHaversineDistances() {
        List<NearbyCourt> found = courts.findNear(CLIFTON_LAT, CLIFTON_LNG, 15);

        assertThat(found).extracting(n -> n.court().name()).containsExactly(
                "Veterans Memorial Park", "Samuel Nelkin County Park", "Demuro Park", "Foley Field");
        assertThat(found.get(0).distanceKm()).isCloseTo(2.784092, within(KM_TOLERANCE));
        assertThat(found.get(1).distanceKm()).isCloseTo(4.571342, within(KM_TOLERANCE));
        assertThat(found.get(2).distanceKm()).isCloseTo(5.057585, within(KM_TOLERANCE));
        assertThat(found.get(3).distanceKm()).isCloseTo(6.679908, within(KM_TOLERANCE));
    }

    @Test
    void radiusExcludesCourtsFartherAway() {
        // Only Veterans Memorial Park (2.78 km) is within 4 km; the next is 4.57 km.
        assertThat(courts.findNear(CLIFTON_LAT, CLIFTON_LNG, 4))
                .extracting(n -> n.court().name())
                .containsExactly("Veterans Memorial Park");
    }

    @Test
    void nothingInRangeIsAnEmptyListNotNull() {
        assertThat(courts.findNear(0.0, 0.0, 100)).isEmpty();
    }

    @Test
    void radiusIsInclusiveAndExact() {
        // A court exactly 1 km due north: 1 km / 111.195 km per degree of
        // latitude. Along a meridian, haversine distance is exactly R * dLat.
        double oneKmNorth = 45.0 + 1.0 / BoundingBox.KM_PER_DEGREE_LAT;
        insertCourt("One km north", oneKmNorth, 10.0);

        assertThat(courts.findNear(45.0, 10.0, 1.001))
                .singleElement()
                .satisfies(n -> assertThat(n.distanceKm()).isCloseTo(1.0, within(1e-6)));
        assertThat(courts.findNear(45.0, 10.0, 0.999)).isEmpty();
    }

    @Test
    void boundingBoxIsWideEnoughAtHighLatitude() {
        // At 70 degrees north a degree of longitude is only ~38 km, so a court
        // 0.25 degrees east is 9.51 km away. A box that forgot to widen
        // longitude by 1/cos(latitude) would be +/-0.09 degrees wide and drop
        // this court before haversine ever saw it. (Checked: with that bug,
        // the same SQL returns nothing.)
        insertCourt("Arctic", 70.0, 25.25);

        assertThat(courts.findNear(70.0, 25.0, 10))
                .singleElement()
                .satisfies(n -> {
                    assertThat(n.court().name()).isEqualTo("Arctic");
                    assertThat(n.distanceKm()).isCloseTo(9.507733, within(KM_TOLERANCE));
                });
    }

    @Test
    void findsCourtsOnBothSidesOfTheAntimeridian() {
        // Near +/-180 a single BETWEEN on longitude would select the wrong side
        // of the planet; BoundingBox gives up on longitude there instead.
        insertCourt("West of 180", 0.0, 179.995);
        insertCourt("East of 180", 0.0, -179.995);

        List<NearbyCourt> found = courts.findNear(0.0, 179.99, 5);

        assertThat(found).extracting(n -> n.court().name()).containsExactly("West of 180", "East of 180");
        assertThat(found.get(0).distanceKm()).isCloseTo(0.555975, within(KM_TOLERANCE));
        assertThat(found.get(1).distanceKm()).isCloseTo(1.667926, within(KM_TOLERANCE));
    }

    @Test
    void equalDistancesComeBackInIdOrder() {
        long first = insertCourt("Twin A", -33.0, 151.0);
        long second = insertCourt("Twin B", -33.0, 151.0);

        assertThat(courts.findNear(-33.0, 151.0, 1))
                .extracting(n -> n.court().id())
                .containsExactly(first, second);
    }

    @Test
    void findByIdKeepsUnknownLightingAsNullNotFalse() {
        // getBoolean() would turn SQL NULL into false ("unlit") -- the bug the
        // row mapper's getObject(..., Boolean.class) avoids.
        Court court = courts.findNear(CLIFTON_LAT, CLIFTON_LNG, 15).get(0).court();

        assertThat(courts.findById(court.id()))
                .hasValueSatisfying(c -> {
                    assertThat(c.name()).isEqualTo("Veterans Memorial Park");
                    assertThat(c.lit()).isNull();
                    assertThat(c.indoor()).isFalse();
                    assertThat(c.courtCount()).isEqualTo(4);
                });
    }

    @Test
    void findByIdMapsLitTrueAndFalse() {
        long lit = insertCourt("Lit", 45.0, 10.0, true);
        long unlit = insertCourt("Unlit", 45.0, 10.0, false);

        assertThat(courts.findById(lit)).hasValueSatisfying(c -> assertThat(c.lit()).isTrue());
        assertThat(courts.findById(unlit)).hasValueSatisfying(c -> assertThat(c.lit()).isFalse());
    }

    @Test
    void findByIdOfUnknownCourtIsEmpty() {
        assertThat(courts.findById(Long.MAX_VALUE)).isEmpty();
    }

    private long insertCourt(String name, double lat, double lng) {
        return insertCourt(name, lat, lng, null);
    }

    private long insertCourt(String name, double lat, double lng, Boolean lit) {
        return jdbc.sql("""
                        INSERT INTO court (name, lat, lng, court_count, lit)
                        VALUES (:name, :lat, :lng, 1, :lit)
                        RETURNING id
                        """)
                .param("name", name)
                .param("lat", lat)
                .param("lng", lng)
                .param("lit", lit, Types.BOOLEAN) // typed, so a null binds as a SQL NULL boolean
                .query(Long.class)
                .single();
    }
}
