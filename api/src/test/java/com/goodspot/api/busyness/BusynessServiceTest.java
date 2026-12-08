package com.goodspot.api.busyness;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.goodspot.api.busyness.signal.BusynessSignal;
import com.goodspot.api.busyness.signal.Signal;
import com.goodspot.api.busyness.signal.SignalContext;
import com.goodspot.api.busyness.signal.SignalProperties;
import com.goodspot.api.court.Court;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/**
 * The service around the scorer: runs every signal, keeps one broken signal
 * from failing the request, and hands signals the court's local time.
 *
 * Uses small hand-written fake signals instead of Mockito. A Signal is a
 * three-method interface, so a fake is shorter than a mock setup and reads
 * like the behaviour it stands for.
 */
class BusynessServiceTest {

    static final ZoneId NJ = ZoneId.of("America/New_York");
    static final SignalProperties PROPS = new SignalProperties(NJ, 0.35, 0.30, 0.40, 0.25, 0.6);
    static final Court COURT = new Court(1, "Veterans Memorial Park", 40.846538, -74.134649, 4, false, null);
    static final Instant SATURDAY_10AM_NJ = Instant.parse("2026-12-12T15:00:00Z");

    /** A signal whose behaviour is a lambda. */
    record FakeSignal(String name, double weight, Function<SignalContext, BusynessSignal> behaviour)
            implements Signal {

        static FakeSignal fixed(String name, double value, double weight, double confidence) {
            return new FakeSignal(name, weight, ctx -> new BusynessSignal(name, value, weight, confidence, "fake"));
        }

        static FakeSignal throwing(String name, double weight) {
            return new FakeSignal(name, weight, ctx -> {
                throw new IllegalStateException("database is down");
            });
        }

        @Override
        public BusynessSignal evaluate(SignalContext context) {
            return behaviour.apply(context);
        }
    }

    @Test
    void scoresFromEverySignal() {
        BusynessService service = new BusynessService(List.of(
                FakeSignal.fixed("day-time", 1, 0.35, 1),
                FakeSignal.fixed("weather", -0.5, 0.30, 1)), PROPS);

        BusynessScore s = service.score(COURT, SATURDAY_10AM_NJ);

        // 0.5 + 0.35 - 0.15 = 0.70
        assertThat(s.score()).isCloseTo(0.70, within(1e-9));
        assertThat(s.signals()).hasSize(2);
    }

    @Test
    void signalThatThrowsBecomesUnavailableAndTheRequestStillScores() {
        BusynessService service = new BusynessService(List.of(
                FakeSignal.fixed("day-time", 1, 0.35, 1),
                FakeSignal.throwing("weather", 0.30)), PROPS);

        BusynessScore s = service.score(COURT, SATURDAY_10AM_NJ);

        BusynessSignal weather = s.signals().stream()
                .filter(r -> r.name().equals("weather")).findFirst().orElseThrow();
        assertThat(weather.confidence()).isZero();
        assertThat(weather.weight()).isEqualTo(0.30);     // keeps its weight, so it costs confidence
        assertThat(weather.detail()).isEqualTo("signal failed");
        // Score from day-time alone; confidence 0.35 of 0.65.
        assertThat(s.score()).isCloseTo(0.85, within(1e-9));
        assertThat(s.confidence()).isCloseTo(0.35 / 0.65, within(1e-9));
    }

    @Test
    void everySignalThrowingStillGivesANeutralAnswerWithZeroConfidence() {
        BusynessService service = new BusynessService(List.of(
                FakeSignal.throwing("a", 0.35),
                FakeSignal.throwing("b", 0.30)), PROPS);

        BusynessScore s = service.score(COURT, SATURDAY_10AM_NJ);

        assertThat(s.score()).isEqualTo(0.5);
        assertThat(s.confidence()).isZero();
    }

    @Test
    void readingsAreListedByNameWhateverOrderSpringInjectedThem() {
        BusynessService service = new BusynessService(List.of(
                FakeSignal.fixed("weather", 0, 0.30, 1),
                FakeSignal.fixed("daylight", 0, 0.40, 1),
                FakeSignal.fixed("holiday", 0, 0.25, 1),
                FakeSignal.fixed("day-time", 0, 0.35, 1)), PROPS);

        List<String> names = service.score(COURT, SATURDAY_10AM_NJ).signals().stream()
                .map(BusynessSignal::name).toList();

        assertThat(names).containsExactly("day-time", "daylight", "holiday", "weather");
    }

    @Test
    void signalsSeeTheCourtsLocalClock() {
        // 03:00 UTC on Dec 26 is still 22:00 on Christmas Day in New Jersey.
        List<SignalContext> seen = new ArrayList<>();
        BusynessService service = new BusynessService(List.of(new FakeSignal("spy", 0.1, ctx -> {
            seen.add(ctx);
            return new BusynessSignal("spy", 0, 0.1, 1, "spy");
        })), PROPS);
        Instant at = Instant.parse("2026-12-26T03:00:00Z");

        service.score(COURT, at);

        assertThat(seen).hasSize(1);
        SignalContext ctx = seen.get(0);
        assertThat(ctx.at()).isEqualTo(at);
        assertThat(ctx.court()).isEqualTo(COURT);
        assertThat(ctx.localTime().getDayOfMonth()).isEqualTo(25);
        assertThat(ctx.localTime().getHour()).isEqualTo(22);
        assertThat(ctx.localTime().getDayOfWeek()).isEqualTo(DayOfWeek.FRIDAY);
    }
}
