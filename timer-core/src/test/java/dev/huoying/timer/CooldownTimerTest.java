package dev.huoying.timer;

import dev.huoying.timer.CooldownTimer.Event;
import dev.huoying.timer.CooldownTimer.Snapshot;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static dev.huoying.timer.CooldownTimer.Decision.*;
import static dev.huoying.timer.CooldownTimer.Side.*;
import static org.junit.jupiter.api.Assertions.*;

class CooldownTimerTest {
    private final AtomicLong now = new AtomicLong(1000);
    private final CooldownRule rule = new CooldownRule("game", "dash", 5000, 0.9, 500);
    private final CooldownTimer timer = new CooldownTimer(rule, now::get);

    @Test
    void measuresFromCaptureTimeAndDoesNotRestartForRepeatedFrames() {
        Event first = new Event(1, 700, OPPONENT, 0.9);
        assertEquals(STARTED, timer.observe(first));
        assertEquals(new Snapshot(1, "", 4700, true), timer.snapshot());
        assertEquals(DUPLICATE_OR_OUT_OF_ORDER, timer.observe(first));
        assertEquals(DUPLICATE_OR_OUT_OF_ORDER, timer.observe(new Event(1, 650, OPPONENT, 1)));
        assertEquals(ALREADY_ACTIVE, timer.observe(new Event(1, 800, OPPONENT, 1)));

        now.set(5700);
        assertEquals(new Snapshot(1, "", 0, false), timer.snapshot());
        assertEquals(ALREADY_ACTIVE, timer.observe(new Event(1, 5699, OPPONENT, 1)));
        assertEquals(STARTED, timer.observe(new Event(1, 5700, OPPONENT, 1)));
        assertEquals(5000, timer.snapshot().remainingMs());
    }

    @Test
    void rejectsNoiseWithoutConsumingAValidObservationFromTheSameFrame() {
        assertEquals(NOT_OPPONENT, timer.observe(new Event(1, 500, SELF, 1)));
        assertEquals(NOT_OPPONENT, timer.observe(new Event(1, 500, UNKNOWN, 1)));
        assertEquals(LOW_CONFIDENCE, timer.observe(new Event(1, 500, OPPONENT, 0.89)));
        assertEquals(FUTURE, timer.observe(new Event(1, 1001, OPPONENT, 1)));
        assertEquals(STALE, timer.observe(new Event(1, 499, OPPONENT, 1)));
        assertEquals(STALE, timer.observe(new Event(1, Long.MIN_VALUE, OPPONENT, 1)));
        assertFalse(timer.snapshot().active());
        assertEquals(STARTED, timer.observe(new Event(1, 500, OPPONENT, 1)));
        assertEquals(4500, timer.snapshot().remainingMs());
    }

    @Test
    void manualOverrideTakesPrecedenceOverQueuedFrames() {
        timer.correct(5000);
        now.addAndGet(250);
        timer.correct(1500);
        now.addAndGet(100);
        assertEquals(1400, timer.snapshot().remainingMs());
        timer.correct(0);
        assertEquals(DUPLICATE_OR_OUT_OF_ORDER, timer.observe(new Event(1, 1300, OPPONENT, 1)));
        assertFalse(timer.snapshot().active());
        now.incrementAndGet();
        assertEquals(STARTED, timer.observe(new Event(1, now.get(), OPPONENT, 1)));
    }

    @Test
    void freshRoundDropsPreviousOpponentAndInFlightDetections() {
        timer.setOpponent(" opponent ");
        timer.correct(5000);
        assertEquals("opponent", timer.snapshot().opponent());
        timer.nextRound();
        assertEquals(new Snapshot(2, "", 0, false), timer.snapshot());
        assertEquals(WRONG_ROUND, timer.observe(new Event(1, now.get(), OPPONENT, 1)));
        assertEquals(STARTED, timer.observe(new Event(2, now.get(), OPPONENT, 1)));
    }

    @Test
    void lateRecognitionCannotOverwriteTheNextRoundOrManualSelection() {
        long capturedRound = timer.snapshot().round();
        timer.nextRound();
        assertFalse(timer.identifyOpponent(capturedRound, "old"));
        assertTrue(timer.identifyOpponent(timer.snapshot().round(), "new"));
        timer.setOpponent("corrected");
        assertFalse(timer.identifyOpponent(timer.snapshot().round(), "delayed"));
        assertEquals("corrected", timer.snapshot().opponent());
    }

    @Test
    void twoAbilityTimersDoNotShareState() {
        var other = new CooldownTimer(new CooldownRule("second", "heal", 3000, 0.7, 250), now::get);
        timer.correct(5000);
        other.observe(new Event(1, now.get(), OPPONENT, 0.75));
        now.addAndGet(3000);
        assertEquals(2000, timer.snapshot().remainingMs());
        assertFalse(other.snapshot().active());
    }

    @Test
    void rejectsInvalidRulesConfidenceAndCorrections() {
        assertThrows(IllegalArgumentException.class, () -> new CooldownRule("", "dash", 1, 0.9, 0));
        assertThrows(IllegalArgumentException.class, () -> new CooldownRule("g", "a", 0, 0.9, 0));
        assertThrows(IllegalArgumentException.class, () -> new CooldownRule("g", "a", 100, 0.9, 100));
        assertThrows(IllegalArgumentException.class, () -> new CooldownRule("g", "a", 100, Double.NaN, 1));
        assertThrows(IllegalArgumentException.class, () -> new Event(1, now.get(), OPPONENT, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> timer.correct(-1));
        assertThrows(IllegalArgumentException.class, () -> timer.correct(5001));
        assertFalse(timer.snapshot().active());
    }
}
