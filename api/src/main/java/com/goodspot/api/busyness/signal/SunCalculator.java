package com.goodspot.api.busyness.signal;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Sunrise and sunset for a date and place, computed locally. No API, no key,
 * no network: the sun's position is arithmetic.
 *
 * Algorithm: the standard "sunrise equation" as published on Wikipedia
 * (en.wikipedia.org/wiki/Sunrise_equation, "Complete calculation on Earth"),
 * which is a simplified form of the NOAA/Meeus solar position formulas.
 * Checked during session 4 against the Python "astral" library for a year of
 * dates at five cities between 34 and 52 degrees of latitude: every sunrise
 * and sunset agreed within about two minutes. The twilight ramp in
 * DaylightSignal is an hour wide, so that is far finer than needed. The -0.833 degree altitude is the conventional sunrise/sunset
 * definition: the top edge of the sun on the horizon, allowing for
 * atmospheric refraction.
 *
 * Elevation and terrain are ignored (they shift sunset by a minute or two).
 *
 * All angles are degrees unless the variable name says otherwise.
 */
public final class SunCalculator {

    /** Julian date of 2000-01-01T12:00Z, the J2000 epoch the formulas count from. */
    private static final double J2000 = 2451545.0;
    /** Julian date of 1970-01-01T00:00Z, for converting back to an Instant. */
    private static final double UNIX_EPOCH_JD = 2440587.5;
    private static final long J2000_EPOCH_DAY = LocalDate.of(2000, 1, 1).toEpochDay();
    private static final double SUNRISE_ALTITUDE = -0.833;
    private static final double EARTH_TILT = 23.4397;

    private SunCalculator() {
    }

    /** What the sun does on a given day at a given place. */
    public sealed interface Day permits Normal, AlwaysUp, AlwaysDown {
    }

    /** The usual case: one sunrise, one sunset. */
    public record Normal(Instant sunrise, Instant sunset) implements Day {
    }

    /** Polar day: the sun never sets. */
    public record AlwaysUp() implements Day {
    }

    /** Polar night: the sun never rises. */
    public record AlwaysDown() implements Day {
    }

    /**
     * Sun events for the solar day nearest the given calendar date at this
     * longitude. For any inhabited longitude that is the same local day.
     *
     * @param date calendar date at the place
     * @param lat  latitude, degrees north
     * @param lng  longitude, degrees EAST (so New Jersey is about -74)
     */
    public static Day on(LocalDate date, double lat, double lng) {
        // Days since J2000, and the mean solar noon at this longitude in that
        // day (fractional days). Longitude east is positive, so a place 74
        // degrees west has noon about 0.2 days (4.9 h) after Greenwich.
        long n = date.toEpochDay() - J2000_EPOCH_DAY;
        double meanSolarNoon = n - lng / 360.0;

        // Where the Earth is in its orbit (mean anomaly) and the correction
        // for the orbit being an ellipse (equation of the centre).
        double m = normalise(357.5291 + 0.98560028 * meanSolarNoon);
        double mRad = Math.toRadians(m);
        double c = 1.9148 * Math.sin(mRad) + 0.0200 * Math.sin(2 * mRad) + 0.0003 * Math.sin(3 * mRad);

        // The sun's position along the ecliptic, then the moment it crosses
        // the meridian (solar transit) as a Julian date.
        double eclipticLng = normalise(m + c + 180 + 102.9372);
        double eclipticRad = Math.toRadians(eclipticLng);
        double transit = J2000 + meanSolarNoon + 0.0053 * Math.sin(mRad) - 0.0069 * Math.sin(2 * eclipticRad);

        // Declination: how far north or south of the equator the sun is today.
        double sinDecl = Math.sin(eclipticRad) * Math.sin(Math.toRadians(EARTH_TILT));
        double cosDecl = Math.cos(Math.asin(sinDecl));

        // Hour angle: how far either side of transit the sun crosses the
        // sunrise altitude. |cos| > 1 means it never does.
        double latRad = Math.toRadians(lat);
        double cosHourAngle = (Math.sin(Math.toRadians(SUNRISE_ALTITUDE)) - Math.sin(latRad) * sinDecl)
                / (Math.cos(latRad) * cosDecl);
        if (cosHourAngle > 1) {
            return new AlwaysDown();
        }
        if (cosHourAngle < -1) {
            return new AlwaysUp();
        }
        double hourAngle = Math.toDegrees(Math.acos(cosHourAngle));

        return new Normal(
                toInstant(transit - hourAngle / 360.0),
                toInstant(transit + hourAngle / 360.0));
    }

    private static double normalise(double degrees) {
        double d = degrees % 360.0;
        return d < 0 ? d + 360.0 : d;
    }

    private static Instant toInstant(double julianDate) {
        long millis = Math.round((julianDate - UNIX_EPOCH_JD) * 86_400_000.0);
        return Instant.ofEpochMilli(millis);
    }
}
