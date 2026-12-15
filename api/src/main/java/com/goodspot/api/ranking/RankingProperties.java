package com.goodspot.api.ranking;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How "quiet" trades off against "close", bound from {@code goodspot.ranking.*}.
 *
 * These weights are a product decision, not a law of nature, which is why
 * they live in configuration (CLAUDE.md) and are recorded in DECISIONS.md.
 * Only their RATIO matters: CourtRanker divides by their sum.
 *
 * @param busynessWeight   importance of a court being quiet
 * @param distanceWeight   importance of a court being close
 * @param defaultRadiusKm  search radius when the caller gives none
 * @param maxRadiusKm      largest radius a caller may ask for
 * @param defaultLimit     how many courts to return when the caller gives no limit
 * @param maxLimit         most courts a caller may ask for
 */
@ConfigurationProperties("goodspot.ranking")
public record RankingProperties(
        double busynessWeight,
        double distanceWeight,
        double defaultRadiusKm,
        double maxRadiusKm,
        int defaultLimit,
        int maxLimit
) {

    public RankingProperties {
        if (!(busynessWeight >= 0) || !(distanceWeight >= 0) || busynessWeight + distanceWeight <= 0) {
            throw new IllegalArgumentException(
                    "goodspot.ranking busyness-weight and distance-weight must be >= 0 and not both 0");
        }
        if (!(defaultRadiusKm > 0) || !(maxRadiusKm >= defaultRadiusKm)) {
            throw new IllegalArgumentException("goodspot.ranking radius settings must satisfy 0 < default <= max");
        }
        if (defaultLimit <= 0 || maxLimit < defaultLimit) {
            throw new IllegalArgumentException("goodspot.ranking limit settings must satisfy 0 < default <= max");
        }
    }
}
