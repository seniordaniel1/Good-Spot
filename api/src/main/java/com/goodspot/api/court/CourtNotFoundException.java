package com.goodspot.api.court;

/**
 * No court has this id.
 *
 * A plain domain exception, deliberately unaware of HTTP: it says what went
 * wrong, and ApiExceptionHandler decides that this means 404. The same
 * exception could be thrown from a scheduled job or a Kafka consumer in v2,
 * where a status code would mean nothing.
 */
public class CourtNotFoundException extends RuntimeException {

    private final long courtId;

    public CourtNotFoundException(long courtId) {
        super("No court with id " + courtId);
        this.courtId = courtId;
    }

    public long courtId() {
        return courtId;
    }
}
