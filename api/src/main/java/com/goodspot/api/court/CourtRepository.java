package com.goodspot.api.court;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class CourtRepository {

    private final JdbcClient jdbc;

    CourtRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Courts within radiusKm of (lat, lng), nearest first.
     *
     * YOU WRITE THIS ONE. The contract:
     *   - returns every court whose great-circle distance <= radiusKm
     *   - ordered by that distance ascending
     *   - empty list when nothing is in range (not null, not an exception)
     *
     * Two stages, in this order, for a reason:
     *
     *   1. Bounding box. Reject most rows with cheap range comparisons on lat
     *      and lng so the index court_lat_lng_idx can be used. One degree of
     *      latitude is ~111 km everywhere. One degree of longitude is ~111 km
     *      at the equator and shrinks as you move toward the poles -- by a
     *      factor you can work out from the latitude you are searching at.
     *      Make the box slightly generous; it only has to not lose rows.
     *
     *   2. Haversine. Compute real distance on the survivors and filter to
     *      radiusKm exactly. Postgres gives you radians(), sin(), cos(),
     *      asin() and sqrt(). Earth mean radius: 6371.0088 km.
     *
     * Use jdbc.sql(...).param(...)... and map rows into NearbyCourt.
     * Bind every value as a parameter -- never concatenate into the SQL.
     */
    public List<NearbyCourt> findNear(double lat, double lng, double radiusKm) {
        throw new UnsupportedOperationException("TODO: implement the bounding-box + haversine query");
    }
}
