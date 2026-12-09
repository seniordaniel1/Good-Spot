package com.goodspot.api;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The real Postgres every integration test runs against.
 *
 * A container as a Spring bean, not a static field with @Container:
 *   - Spring starts it before the DataSource needs it and stops it when the
 *     context closes, so its lifetime matches the app's.
 *   - Spring caches test contexts. Every IT that has the same configuration
 *     (they all extend {@link IntegrationTest}) reuses one context, so the
 *     whole IT suite starts ONE container, not one per test class.
 *
 * {@code @ServiceConnection} reads the container's random host port, user and
 * password and supplies them as the DataSource's connection details. That
 * replaces the spring.datasource.* values in application.yml for tests, with
 * no @DynamicPropertySource plumbing.
 *
 * postgres:16-alpine is the same image docker-compose.yml runs, so tests see
 * the same Postgres major version as local development. Flyway runs V1..Vn on
 * the empty container at startup, exactly as it would on a fresh RDS
 * instance -- so the tests also prove the migrations apply from scratch.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    static final String POSTGRES_IMAGE = "postgres:16-alpine";

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgresContainer() {
        return new PostgreSQLContainer(POSTGRES_IMAGE);
    }
}
