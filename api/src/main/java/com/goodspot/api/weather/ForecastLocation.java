package com.goodspot.api.weather;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * A point rounded to the 4 decimal places (about 11 m) that NWS's /points
 * endpoint accepts. This rounded point is the cache key: two courts closer
 * together than that share one forecast, which is correct -- NWS's forecast
 * grid cells are about 2.5 km wide.
 *
 * BigDecimal with a fixed scale of 4, so equals()/hashCode() behave
 * (BigDecimal.equals treats 1.5 and 1.50 as different) and the value maps
 * exactly onto the NUMERIC(_, 4) columns in weather_location.
 */
public record ForecastLocation(BigDecimal lat, BigDecimal lng) {

    static final int SCALE = 4;

    public ForecastLocation {
        if (lat.scale() != SCALE || lng.scale() != SCALE) {
            throw new IllegalArgumentException("Use ForecastLocation.of(); scale must be " + SCALE);
        }
    }

    public static ForecastLocation of(double lat, double lng) {
        if (lat < -90 || lat > 90 || lng < -180 || lng > 180 || Double.isNaN(lat) || Double.isNaN(lng)) {
            throw new IllegalArgumentException("Not a valid coordinate: " + lat + ", " + lng);
        }
        return new ForecastLocation(round(lat), round(lng));
    }

    private static BigDecimal round(double value) {
        // BigDecimal.valueOf goes through Double.toString, so 40.84655 stays
        // 40.84655 instead of becoming 40.846549999... before rounding.
        return BigDecimal.valueOf(value).setScale(SCALE, RoundingMode.HALF_UP);
    }

    /** As NWS wants it in the URL: no trailing zeros, never scientific notation. */
    String latText() {
        return lat.stripTrailingZeros().toPlainString();
    }

    String lngText() {
        return lng.stripTrailingZeros().toPlainString();
    }

    @Override
    public String toString() {
        return latText() + "," + lngText();
    }
}
