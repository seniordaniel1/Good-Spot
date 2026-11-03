package com.goodspot.api.court;

/**
 * A court's fixed attributes, mirroring the court table.
 *
 * lit is a boxed Boolean, not a primitive, because NULL in the database means
 * "lighting unknown" -- distinct from "not lit". Session 4's daylight signal
 * lowers its confidence for unknown rather than assuming the worse case.
 */
public record Court(
        long id,
        String name,
        double lat,
        double lng,
        int courtCount,
        boolean indoor,
        Boolean lit
) {
}
