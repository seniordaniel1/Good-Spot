package com.goodspot.api.court;

import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class CourtRepository {

    /**
     * One court row -> Court, shared by every query that returns courts.
     *
     * lit uses getObject(..., Boolean.class), not getBoolean(): getBoolean()
     * turns NULL into false -- exactly the "unknown means unlit" bug V1 warns about.
     */
    private static final RowMapper<Court> COURT = (rs, rowNum) -> new Court(
            rs.getLong("id"),
            rs.getString("name"),
            rs.getDouble("lat"),
            rs.getDouble("lng"),
            rs.getInt("court_count"),
            rs.getBoolean("indoor"),
            rs.getObject("lit", Boolean.class));

    private final JdbcClient jdbc;

    CourtRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /*
     * Two stages, in this order, for a reason:
     *
     *   1. Bounding box (the inner WHERE). Plain range comparisons on lat and
     *      lng, which can use court_lat_lng_idx. Computed in Java by
     *      BoundingBox so the SQL stays simple and the math is unit-tested.
     *
     *   2. Haversine (the inner SELECT + outer WHERE). Real great-circle
     *      distance, computed only for rows that survived the box, then
     *      filtered to radiusKm exactly.
     *
     * Haversine, with phi = latitude and lambda = longitude in radians:
     *
     *   a = sin^2(dphi / 2) + cos(phi1) * cos(phi2) * sin^2(dlambda / 2)
     *   d = 2 * R * asin(sqrt(a))
     *
     * LEAST(1, ...) guards asin(): floating-point rounding can push sqrt(a) a
     * hair above 1 for near-antipodal points, and Postgres raises "input is out
     * of range" instead of returning NaN.
     *
     * The subquery exists so distance_km is computed once and can be used in
     * both WHERE and ORDER BY; Postgres does not let WHERE reference a SELECT
     * alias from the same level.
     *
     * id is a tie-breaker so equal distances come back in a stable order.
     *
     * Every value is a bound parameter. Nothing is concatenated into the SQL.
     */
    private static final String FIND_NEAR_SQL = """
            SELECT id, name, lat, lng, court_count, indoor, lit, distance_km
            FROM (
                SELECT c.*,
                       2 * :earthRadiusKm * asin(LEAST(1, sqrt(
                           power(sin(radians(c.lat - :lat) / 2), 2)
                         + cos(radians(:lat)) * cos(radians(c.lat))
                         * power(sin(radians(c.lng - :lng) / 2), 2)
                       ))) AS distance_km
                FROM court c
                WHERE c.lat BETWEEN :minLat AND :maxLat
                  AND c.lng BETWEEN :minLng AND :maxLng
            ) nearby
            WHERE distance_km <= :radiusKm
            ORDER BY distance_km, id
            """;

    /**
     * Courts within radiusKm of (lat, lng), nearest first.
     *
     *   - returns every court whose great-circle distance <= radiusKm
     *   - ordered by that distance ascending
     *   - empty list when nothing is in range (not null, not an exception)
     */
    public List<NearbyCourt> findNear(double lat, double lng, double radiusKm) {
        BoundingBox box = BoundingBox.around(lat, lng, radiusKm);

        return jdbc.sql(FIND_NEAR_SQL)
                .param("earthRadiusKm", BoundingBox.EARTH_RADIUS_KM)
                .param("lat", lat)
                .param("lng", lng)
                .param("minLat", box.minLat())
                .param("maxLat", box.maxLat())
                .param("minLng", box.minLng())
                .param("maxLng", box.maxLng())
                .param("radiusKm", radiusKm)
                .query((rs, rowNum) -> new NearbyCourt(
                        COURT.mapRow(rs, rowNum),
                        rs.getDouble("distance_km")))
                .list();
    }

    /** One court by primary key; empty if no such court. */
    public Optional<Court> findById(long id) {
        return jdbc.sql("SELECT id, name, lat, lng, court_count, indoor, lit FROM court WHERE id = :id")
                .param("id", id)
                .query(COURT)
                .optional();
    }
}
