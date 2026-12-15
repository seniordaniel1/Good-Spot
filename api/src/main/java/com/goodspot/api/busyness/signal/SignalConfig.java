package com.goodspot.api.busyness.signal;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Registers {@link SignalProperties} (goodspot.signals.*) as a bean. */
@Configuration
@EnableConfigurationProperties(SignalProperties.class)
class SignalConfig {
}
