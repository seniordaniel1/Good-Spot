package com.goodspot.api;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * One Clock for the whole app, injected wherever "now" matters.
 *
 * Code that calls Instant.now() directly can't be tested at a chosen moment;
 * code that asks an injected Clock can be handed Clock.fixed(...) in a test.
 * That matters from here on: cache freshness now, and day-of-week, daylight
 * and holiday signals in session 4.
 */
@Configuration
class TimeConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
