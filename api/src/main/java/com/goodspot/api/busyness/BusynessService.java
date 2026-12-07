package com.goodspot.api.busyness;

import com.goodspot.api.busyness.signal.BusynessSignal;
import com.goodspot.api.busyness.signal.Signal;
import com.goodspot.api.busyness.signal.SignalContext;
import com.goodspot.api.busyness.signal.SignalProperties;
import com.goodspot.api.court.Court;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Runs every signal for a court and time, and scores the result.
 *
 * Spring injects all Signal beans as a list. This class never names a
 * specific signal, which is what makes "add a signal" a one-file change.
 *
 * One failing signal must not fail the request: an exception from a signal
 * becomes an unavailable reading (confidence 0), the score is computed from
 * the rest, and the overall confidence drops by that signal's share.
 */
@Service
public class BusynessService {

    private static final Logger log = LoggerFactory.getLogger(BusynessService.class);

    private final List<Signal> signals;
    private final ZoneId zone;

    BusynessService(List<Signal> signals, SignalProperties props) {
        // Fixed order (by name) so API responses list signals consistently,
        // whatever order Spring happened to create the beans in.
        this.signals = signals.stream().sorted(Comparator.comparing(Signal::name)).toList();
        this.zone = props.zone();
    }

    public BusynessScore score(Court court, Instant at) {
        SignalContext context = new SignalContext(court, at, at.atZone(zone));
        List<BusynessSignal> readings = new ArrayList<>(signals.size());
        for (Signal signal : signals) {
            readings.add(evaluateSafely(signal, context));
        }
        return BusynessScorer.score(readings);
    }

    /** The zone used for local time, exposed so responses can show it. */
    public ZoneId zone() {
        return zone;
    }

    private static BusynessSignal evaluateSafely(Signal signal, SignalContext context) {
        try {
            return signal.evaluate(context);
        } catch (RuntimeException e) {
            // ERROR, not WARN: signals are supposed to handle their own
            // expected failures (WeatherSignal handles NWS being down). Getting
            // here means a bug or a broken dependency such as the database.
            log.error("Signal {} failed for court {} at {}", signal.name(), context.court().id(), context.at(), e);
            return BusynessSignal.unavailable(signal.name(), signal.weight(), "signal failed");
        }
    }
}
