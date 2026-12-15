package com.goodspot.api;

import com.goodspot.api.weather.NwsClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Base class for every integration test (*IT): the whole application, wired
 * by Spring, against a real Postgres in Docker.
 *
 * What is real and what is not, on purpose:
 *   - REAL: Spring wiring, Flyway migrations, every SQL statement, JDBC type
 *     mapping (NULL, TIMESTAMPTZ, NUMERIC), transactions, JSON serialisation,
 *     request validation. These are what unit tests cannot see.
 *   - FAKE: NwsClient only. It talks to api.weather.gov, an external service we
 *     do not control; a test that fails because NWS had a bad minute tells us
 *     nothing about our code. NwsClient's own HTTP behaviour is covered by
 *     NwsClientTest against a mock HTTP server.
 *
 * Why a shared base class rather than annotations on each test: Spring caches
 * one application context per distinct configuration. If one IT mocked
 * NwsClient and another didn't, they'd need two contexts and two Postgres
 * containers. One base class keeps the configuration identical, so the suite
 * starts one context and one container. Mockito resets the mock after each
 * test, so stubbing in one test never leaks into the next.
 *
 * failure-backoff is 0 here because WeatherService remembers NWS failures in
 * memory, and that memory lives in the shared context. With the production 5
 * minutes, a test that makes NWS fail would silently stop the NEXT test from
 * calling NWS for the same court. The backoff itself is unit-tested in
 * WeatherServiceTest.
 *
 * Tests that insert or change rows are @Transactional: Spring rolls the
 * transaction back after each test, so every test starts from exactly the
 * migrated, seeded database.
 */
@SpringBootTest(properties = "goodspot.nws.failure-backoff=0s")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
public abstract class IntegrationTest {

    @MockitoBean
    protected NwsClient nws;
}
