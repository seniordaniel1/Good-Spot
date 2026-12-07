package com.goodspot.api.busyness.signal;

/**
 * One source of evidence about busyness.
 *
 * Every implementation is a Spring bean; BusynessService receives them all as
 * a List<Signal> and never names any of them. So adding a signal is "write a
 * new @Component", and removing one is "delete it" -- the scorer is not
 * touched either way. In v2 the same interface sits behind a Kafka consumer
 * instead of a method call: a change in transport, not in the model.
 *
 * Contract:
 *   - evaluate() should return a reading, not throw. A signal that cannot
 *     decide returns {@link BusynessSignal#unavailable}. (BusynessService still
 *     guards against a throw, so one buggy signal can't fail the request.)
 *   - weight() must be the same weight evaluate() puts on its reading; the
 *     service uses it when evaluate() throws.
 */
public interface Signal {

    /** Stable identifier, e.g. "weather". */
    String name();

    /** Configured weight for this signal. */
    double weight();

    BusynessSignal evaluate(SignalContext context);
}
