package com.goodspot.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * The Flyway migrations, applied to an empty Postgres, produce the schema and
 * seed data the code relies on -- and the database itself refuses bad rows.
 *
 * Why test constraints at all: a CHECK constraint is the last line of defence
 * if a future bug (or a hand-written SQL fix in production) tries to store a
 * latitude of 91 or a 150% chance of rain. These tests prove the guard exists
 * and actually fires. They can only run against real Postgres; an in-memory
 * stand-in database would not enforce Postgres's DDL the same way.
 */
@Transactional
class MigrationIT extends IntegrationTest {

    @Autowired
    JdbcClient jdbc;

    @Test
    void everyMigrationAppliedInOrderAndSucceeded() {
        List<String> versions = jdbc.sql("""
                        SELECT version FROM flyway_schema_history
                        WHERE success AND version IS NOT NULL
                        ORDER BY installed_rank
                        """)
                .query(String.class)
                .list();

        assertThat(versions).containsExactly("1", "2", "3");
    }

    @Test
    void seedsTheFourCliftonAreaCourtsWithLightingUnknown() {
        List<String> names = jdbc.sql("SELECT name FROM court ORDER BY id").query(String.class).list();
        assertThat(names).containsExactly(
                "Veterans Memorial Park", "Samuel Nelkin County Park", "Demuro Park", "Foley Field");

        // NULL, not false: "unknown" must survive as unknown (see V1, V2).
        Integer litKnown = jdbc.sql("SELECT count(*) FROM court WHERE lit IS NOT NULL").query(Integer.class).single();
        assertThat(litKnown).isZero();
    }

    @Test
    void courtRejectsLatitudeOutOfRange() {
        assertThatThrownBy(() -> insertCourt(91.0, -74.0, 1))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("court_lat_range");
    }

    @Test
    void courtRejectsLongitudeOutOfRange() {
        assertThatThrownBy(() -> insertCourt(40.0, -181.0, 1))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("court_lng_range");
    }

    @Test
    void courtRejectsZeroCourts() {
        assertThatThrownBy(() -> insertCourt(40.0, -74.0, 0))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("court_count_positive");
    }

    @Test
    void weatherHourRejectsPrecipitationOver100Percent() {
        long locationId = insertWeatherLocation();
        assertThatThrownBy(() -> jdbc.sql("""
                        INSERT INTO weather_hour (location_id, starts_at, ends_at, precipitation_chance_pct)
                        VALUES (:id, TIMESTAMPTZ '2026-12-12 15:00Z', TIMESTAMPTZ '2026-12-12 16:00Z', 101)
                        """)
                .param("id", locationId)
                .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("weather_hour_precip");
    }

    @Test
    void weatherHourRejectsAnHourThatEndsBeforeItStarts() {
        long locationId = insertWeatherLocation();
        assertThatThrownBy(() -> jdbc.sql("""
                        INSERT INTO weather_hour (location_id, starts_at, ends_at)
                        VALUES (:id, TIMESTAMPTZ '2026-12-12 16:00Z', TIMESTAMPTZ '2026-12-12 15:00Z')
                        """)
                .param("id", locationId)
                .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("weather_hour_order");
    }

    private void insertCourt(double lat, double lng, int courtCount) {
        jdbc.sql("INSERT INTO court (name, lat, lng, court_count) VALUES ('test', :lat, :lng, :n)")
                .param("lat", lat)
                .param("lng", lng)
                .param("n", courtCount)
                .update();
    }

    private long insertWeatherLocation() {
        return jdbc.sql("""
                        INSERT INTO weather_location (lat, lng, forecast_hourly_url, fetched_at)
                        VALUES (1.0000, 2.0000, 'https://example.test/hourly', now())
                        RETURNING id
                        """)
                .query(Long.class)
                .single();
    }
}
