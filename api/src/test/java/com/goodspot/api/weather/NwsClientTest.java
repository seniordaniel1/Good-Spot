package com.goodspot.api.weather;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * NwsClient against a fake HTTP server. MockRestServiceServer swaps out the
 * RestClient's transport, so these tests run real request building and real
 * JSON parsing without touching the network.
 *
 * The JSON fixtures in src/test/resources/nws/ were written by hand in the
 * shape NWS documents (trimmed), not captured from a live response -- the
 * environment that wrote them could not reach api.weather.gov.
 */
class NwsClientTest {

    static final String USER_AGENT = "GoodSpot-test (test@example.com)";
    static final MediaType GEO_JSON = MediaType.parseMediaType(NwsConfig.GEO_JSON);
    static final String HOURLY_URL = "https://api.weather.gov/gridpoints/OKX/26,40/forecast/hourly";

    private MockRestServiceServer server;
    private NwsClient client;

    static NwsProperties props() {
        return new NwsProperties("https://api.weather.gov", USER_AGENT,
                Duration.ofSeconds(3), Duration.ofSeconds(5),
                Duration.ofHours(1), Duration.ofHours(12), Duration.ofMinutes(5),
                Duration.ZERO, Duration.ofSeconds(2));
    }

    @BeforeEach
    void setUp() {
        NwsProperties props = props();
        RestClient.Builder builder = NwsConfig.applyNwsDefaults(RestClient.builder(), props);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new NwsClient(builder.build(), new RateLimiter(Duration.ZERO, Duration.ZERO), props);
    }

    @Test
    void pointsLookupSendsUserAgentAndReturnsHourlyUrl() throws IOException {
        server.expect(requestTo("https://api.weather.gov/points/40.8465,-74.1346"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("User-Agent", USER_AGENT))
                .andExpect(header("Accept", NwsConfig.GEO_JSON))
                .andRespond(withSuccess(fixture("points.json"), GEO_JSON));

        String url = client.forecastHourlyUrl(ForecastLocation.of(40.846538, -74.134649));

        assertThat(url).isEqualTo(HOURLY_URL);
        server.verify();
    }

    @Test
    void hourlyForecastIsParsedIntoUtcInstantsAndNumbers() throws IOException {
        server.expect(requestTo(HOURLY_URL))
                .andExpect(header("User-Agent", USER_AGENT))
                .andRespond(withSuccess(fixture("forecast-hourly.json"), GEO_JSON));

        List<HourlyWeather> hours = client.hourlyForecast(HOURLY_URL);

        assertThat(hours).hasSize(2);
        HourlyWeather first = hours.get(0);
        // 08:00 at -05:00 is 13:00 UTC.
        assertThat(first.startsAt()).isEqualTo(Instant.parse("2026-12-06T13:00:00Z"));
        assertThat(first.endsAt()).isEqualTo(Instant.parse("2026-12-06T14:00:00Z"));
        assertThat(first.temperatureF()).isEqualTo(38);
        assertThat(first.windSpeedMph()).isEqualTo(10);
        assertThat(first.precipitationChancePct()).isEqualTo(2);
        assertThat(first.shortForecast()).isEqualTo("Sunny");

        HourlyWeather second = hours.get(1);
        assertThat(second.windSpeedMph()).as("upper end of '5 to 15 mph'").isEqualTo(15);
        assertThat(second.precipitationChancePct()).as("null stays unknown, not 0").isNull();
    }

    @Test
    void serverErrorBecomesNwsUnavailable() {
        server.expect(requestTo(HOURLY_URL)).andRespond(withServerError());

        assertThatThrownBy(() -> client.hourlyForecast(HOURLY_URL))
                .isInstanceOf(NwsUnavailableException.class);
    }

    @Test
    void emptyPeriodsBecomeNwsUnavailable() {
        server.expect(requestTo(HOURLY_URL))
                .andRespond(withSuccess("{\"properties\":{\"periods\":[]}}", GEO_JSON));

        assertThatThrownBy(() -> client.hourlyForecast(HOURLY_URL))
                .isInstanceOf(NwsUnavailableException.class);
    }

    @Test
    void malformedPeriodBecomesNwsUnavailable() {
        server.expect(requestTo(HOURLY_URL))
                .andRespond(withSuccess("""
                        {"properties":{"periods":[{"startTime":"not a time","endTime":"2026-12-06T09:00:00-05:00"}]}}
                        """, GEO_JSON));

        assertThatThrownBy(() -> client.hourlyForecast(HOURLY_URL))
                .isInstanceOf(NwsUnavailableException.class);
    }

    @Test
    void refusesToFollowAForecastUrlOnAnotherHost() {
        server.expect(requestTo("https://api.weather.gov/points/40.8465,-74.1346"))
                .andRespond(withSuccess("""
                        {"properties":{"forecastHourly":"https://evil.example.com/steal"}}
                        """, GEO_JSON));

        assertThatThrownBy(() -> client.forecastHourlyUrl(ForecastLocation.of(40.8465, -74.1346)))
                .isInstanceOf(NwsUnavailableException.class)
                .hasMessageContaining("Refusing");
        assertThatThrownBy(() -> client.hourlyForecast("https://evil.example.com/steal"))
                .isInstanceOf(NwsUnavailableException.class);
    }

    @Test
    void rateLimiterRefusalSkipsTheRequest() {
        // maxWait 0 and a 1-hour interval: the first call takes the only slot.
        NwsProperties props = props();
        RestClient.Builder builder = NwsConfig.applyNwsDefaults(RestClient.builder(), props);
        MockRestServiceServer strictServer = MockRestServiceServer.bindTo(builder).build();
        NwsClient strict = new NwsClient(builder.build(),
                new RateLimiter(Duration.ofHours(1), Duration.ZERO), props);
        strictServer.expect(requestTo(HOURLY_URL)).andRespond(withServerError());

        assertThatThrownBy(() -> strict.hourlyForecast(HOURLY_URL)).isInstanceOf(NwsUnavailableException.class);
        assertThatThrownBy(() -> strict.hourlyForecast(HOURLY_URL))
                .isInstanceOf(NwsUnavailableException.class)
                .hasMessageContaining("rate limit");
        // Exactly one request reached the server.
        strictServer.verify();
    }

    @Test
    void celsiusIsConvertedAndUnknownUnitIsDropped() {
        var celsius = new NwsResponses.Period("2026-12-06T08:00:00-05:00", "2026-12-06T09:00:00-05:00",
                10, "C", "0 mph", null, "Clear");
        var weird = new NwsResponses.Period("2026-12-06T08:00:00-05:00", "2026-12-06T09:00:00-05:00",
                10, "K", "0 mph", null, "Clear");

        assertThat(NwsClient.toHourlyWeather(celsius).temperatureF()).isEqualTo(50);
        assertThat(NwsClient.toHourlyWeather(weird).temperatureF()).isNull();
        assertThat(NwsClient.toHourlyWeather(celsius).windSpeedMph()).as("calm is a real 0").isZero();
    }

    private static String fixture(String name) throws IOException {
        return new ClassPathResource("nws/" + name).getContentAsString(StandardCharsets.UTF_8);
    }
}
