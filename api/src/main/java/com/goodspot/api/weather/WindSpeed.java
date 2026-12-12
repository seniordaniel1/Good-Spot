package com.goodspot.api.weather;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses NWS's wind speed text into a number.
 *
 * NWS returns wind as a display string, not a number:
 *   "10 mph"        -- the usual hourly form
 *   "5 to 10 mph"   -- a range, common in the 12-hour forecast
 *   "0 mph"         -- calm
 *
 * For a range we take the HIGHER number. The question we are answering is
 * "will wind make people stay home", and the upper end is what players feel.
 * Anything we can't read becomes null (unknown), never 0 (calm) -- a parsing
 * failure must not look like perfect weather.
 */
final class WindSpeed {

    private static final Pattern NUMBER = Pattern.compile("\\d+");

    private WindSpeed() {
    }

    static Integer parseMph(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        // Units other than mph would mean NWS changed format or we asked for SI
        // units by accident. Refuse rather than mislabel km/h as mph.
        if (!text.toLowerCase().contains("mph")) {
            return null;
        }
        Matcher m = NUMBER.matcher(text);
        Integer max = null;
        while (m.find()) {
            int n = Integer.parseInt(m.group());
            if (max == null || n > max) {
                max = n;
            }
        }
        return max;
    }
}
