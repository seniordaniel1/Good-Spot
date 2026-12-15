package com.goodspot.api.error;

/**
 * A request parameter that is well-formed but not allowed, for checks that
 * can't be written as a validation annotation -- typically because the limit
 * comes from configuration (annotation values must be compile-time constants).
 *
 * ApiExceptionHandler turns it into the same 400 body as an annotation
 * failure, so a client parses one error shape whichever way a parameter was
 * checked.
 *
 * @param parameter     the query parameter's name, as the client sent it
 * @param reason        what is wrong, e.g. "must be between 1 and 50"
 * @param rejectedValue the value that was refused; may be null
 */
public class InvalidRequestParameterException extends RuntimeException {

    private final String parameter;
    private final String reason;
    private final transient Object rejectedValue;

    public InvalidRequestParameterException(String parameter, String reason, Object rejectedValue) {
        super(parameter + " " + reason);
        this.parameter = parameter;
        this.reason = reason;
        this.rejectedValue = rejectedValue;
    }

    public String parameter() {
        return parameter;
    }

    public String reason() {
        return reason;
    }

    public Object rejectedValue() {
        return rejectedValue;
    }
}
