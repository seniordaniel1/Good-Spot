package com.goodspot.api.weather;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

/**
 * The few fields we read from NWS's JSON, as records Jackson fills in.
 *
 * ignoreUnknown = true everywhere: NWS responses carry dozens of fields we
 * don't use, and NWS adds fields over time. Failing on an unknown field would
 * turn an harmless upstream addition into an outage.
 *
 * Times are kept as Strings here and parsed in NwsClient, so a malformed time
 * becomes our own clear error rather than depending on Jackson's date settings.
 */
final class NwsResponses {

    private NwsResponses() {
    }

    /** GET /points/{lat},{lng} -- maps a coordinate to its forecast grid. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Points(PointsProperties properties) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record PointsProperties(String forecastHourly) {
    }

    /** GET /gridpoints/{office}/{x},{y}/forecast/hourly */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record HourlyForecast(HourlyForecastProperties properties) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record HourlyForecastProperties(List<Period> periods) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Period(
            String startTime,
            String endTime,
            Integer temperature,
            String temperatureUnit,
            String windSpeed,
            QuantitativeValue probabilityOfPrecipitation,
            String shortForecast
    ) {
    }

    /** NWS's {"unitCode": "wmoUnit:percent", "value": 20} wrapper. value may be null. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record QuantitativeValue(String unitCode, Double value) {
    }
}
