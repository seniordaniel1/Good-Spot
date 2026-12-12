package com.goodspot.api.weather;

import java.net.http.HttpClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Builds the HTTP client used only for NWS.
 *
 * A dedicated RestClient rather than a shared one, so NWS's user agent,
 * Accept header and timeouts can't leak onto calls to anything else.
 */
@Configuration
@EnableConfigurationProperties(NwsProperties.class)
class NwsConfig {

    /** NWS's native format. Plain application/json also works but is less documented. */
    static final String GEO_JSON = "application/geo+json";

    @Bean
    RestClient nwsRestClient(NwsProperties props) {
        // The JDK's built-in HttpClient (java.net.http), no extra dependency.
        // Without explicit timeouts a hung NWS connection would hold a request
        // thread indefinitely -- the most common way one slow dependency takes
        // a whole service down.
        HttpClient jdk = HttpClient.newBuilder()
                .connectTimeout(props.connectTimeout())
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(jdk);
        requestFactory.setReadTimeout(props.readTimeout());

        return applyNwsDefaults(RestClient.builder(), props)
                .requestFactory(requestFactory)
                .build();
    }

    /**
     * Base URL and headers, separated from the transport so the unit test can
     * apply exactly the same settings to a mock server.
     */
    static RestClient.Builder applyNwsDefaults(RestClient.Builder builder, NwsProperties props) {
        return builder
                .baseUrl(props.baseUrl())
                .defaultHeader(HttpHeaders.USER_AGENT, props.userAgent())
                .defaultHeader(HttpHeaders.ACCEPT, GEO_JSON);
    }

    @Bean
    RateLimiter nwsRateLimiter(NwsProperties props) {
        return new RateLimiter(props.minRequestInterval(), props.maxRateLimitWait());
    }
}
