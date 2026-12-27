package dev.huoying.capture;

import dev.huoying.recognition.ChakraObservation;
import dev.huoying.recognition.ChakraTracker;
import dev.huoying.recognition.FrameObservation;
import dev.huoying.recognition.OfflineRecognitionProfile;
import dev.huoying.recognition.RecognitionCoordinator;
import dev.huoying.timer.CooldownRule;
import dev.huoying.timer.CooldownTimer;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class RecognitionCoordinatorSinkTest {
    @Test
    void forwardsStructuredObservationAndRetainsLatestOutcome() {
        var clock = new AtomicLong(1_000);
        var timer = new CooldownTimer(
                new CooldownRule("huoying", "substitution", 15_000, 0.8, 1_000), clock::get);
        var coordinator = new RecognitionCoordinator(
                timer, new OfflineRecognitionProfile(0.8, 0.8, 2, 250));
        var sink = new RecognitionCoordinatorSink(coordinator);

        sink.accept(observation(700, 0.95, 0.95, null));
        sink.accept(observation(760, 0.95, 0.96, 0.75));

        assertSame(coordinator, sink.coordinator());
        assertEquals(2, sink.observationCount());
        assertNotNull(sink.lastOutcome());
        assertEquals(CooldownTimer.Decision.STARTED, sink.lastOutcome().substitutionDecision());
        assertEquals("宇智波鼬", sink.lastOutcome().snapshot().opponent());
        assertEquals(ChakraTracker.Decision.INITIALIZED, sink.lastOutcome().chakraDecision());
    }

    @Test
    void rejectsNullObservationsBeforeMutatingState() {
        var clock = new AtomicLong(1_000);
        var timer = new CooldownTimer(
                new CooldownRule("huoying", "substitution", 15_000, 0.8, 1_000), clock::get);
        var sink = new RecognitionCoordinatorSink(
                new RecognitionCoordinator(timer, OfflineRecognitionProfile.initial()));

        assertThrows(NullPointerException.class, () -> sink.accept(null));
        assertEquals(0, sink.observationCount());
        assertNull(sink.lastOutcome());
    }

    private static StructuredObservation observation(
            long atMs, double opponentConfidence, double substitutionConfidence, Double chakra) {
        var frame = new FrameObservation(1, atMs, "宇智波鼬", opponentConfidence, substitutionConfidence);
        var reading = chakra == null ? null : new ChakraObservation(1, atMs, chakra, 0.95);
        return new StructuredObservation(frame, reading);
    }
}
