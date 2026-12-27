package dev.huoying.recognition;

import dev.huoying.timer.CooldownRule;
import dev.huoying.timer.CooldownTimer;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static dev.huoying.timer.CooldownTimer.Decision.*;
import static org.junit.jupiter.api.Assertions.*;

class RecognitionCoordinatorTest {
    private final AtomicLong now = new AtomicLong(1_000);
    private final CooldownTimer timer = new CooldownTimer(
            new CooldownRule("huoying", "substitution", 15_000, 0.8, 1_000), now::get);
    private final RecognitionCoordinator coordinator = new RecognitionCoordinator(
            timer, new OfflineRecognitionProfile(0.8, 0.8, 2, 250));

    @Test
    void acceptsOpponentNameOnceAndStartsAfterTwoHighFrames() {
        assertFalse(coordinator.accept(new FrameObservation(1, 700, "", 0, 0)).opponentAccepted());
        var first = coordinator.accept(new FrameObservation(1, 710, "宇智波鼬", 0.95, 0.95));
        assertTrue(first.opponentAccepted());
        assertEquals(LOW_CONFIDENCE, first.substitutionDecision());
        var second = coordinator.accept(new FrameObservation(1, 760, "宇智波鼬", 0.95, 0.96));
        assertEquals(STARTED, second.substitutionDecision());
        assertEquals("宇智波鼬", second.snapshot().opponent());
        assertTrue(second.snapshot().remainingMs() <= 15_000);
    }

    @Test
    void doesNotTriggerRepeatedFramesUntilSignalFallsBelowThreshold() {
        coordinator.accept(new FrameObservation(1, 700, "A", 1, 1));
        assertEquals(STARTED, coordinator.accept(new FrameObservation(1, 710, "A", 1, 1))
                .substitutionDecision());
        assertEquals(LOW_CONFIDENCE, coordinator.accept(new FrameObservation(1, 720, "A", 1, 1))
                .substitutionDecision());
        coordinator.accept(new FrameObservation(1, 730, "A", 1, 0));
        assertEquals(LOW_CONFIDENCE, coordinator.accept(new FrameObservation(1, 740, "A", 1, 1))
                .substitutionDecision());
        assertEquals(ALREADY_ACTIVE, coordinator.accept(new FrameObservation(1, 750, "A", 1, 1))
                .substitutionDecision());
    }

    @Test
    void skipsOldRoundsAndMovesForwardWithoutNetwork() {
        coordinator.accept(new FrameObservation(1, 700, "A", 1, 0));
        var next = coordinator.accept(new FrameObservation(2, 800, "B", 1, 0));
        assertEquals(2, next.snapshot().round());
        assertEquals("B", next.snapshot().opponent());
        assertEquals(WRONG_ROUND, coordinator.accept(new FrameObservation(1, 810, "old", 1, 1))
                .substitutionDecision());
    }

    @Test
    void resetsHighFrameSequenceAfterALongGap() {
        coordinator.accept(new FrameObservation(1, 700, "A", 1, 1));
        now.set(2_000);
        var afterGap = coordinator.accept(new FrameObservation(1, 1_100, "A", 1, 1));
        assertEquals(LOW_CONFIDENCE, afterGap.substitutionDecision());
        assertEquals(STARTED, coordinator.accept(new FrameObservation(1, 1_120, "A", 1, 1))
                .substitutionDecision());
    }

    @Test
    void defaultFusedCoordinatorKeepsRejectingCandidateChakraConfidence() {
        var fusedTimer = new CooldownTimer(
                new CooldownRule("huoying", "substitution", 15_000, 0.8, 1_000), now::get);
        var fused = RecognitionCoordinator.fused(
                fusedTimer, new OfflineRecognitionProfile(0.8, 0.8, 2, 250));

        var first = fused.accept(new FrameObservation(1, 700, "", 0, 0.95),
                new ChakraObservation(1, 700, 1.0, 0.45));
        var second = fused.accept(new FrameObservation(1, 710, "", 0, 0.95),
                new ChakraObservation(1, 710, 0.75, 0.45));

        assertEquals(ChakraTracker.Decision.LOW_CONFIDENCE, first.chakraDecision());
        assertEquals(ChakraTracker.Decision.LOW_CONFIDENCE, second.chakraDecision());
        assertEquals(LOW_CONFIDENCE, second.substitutionDecision());
        assertFalse(fusedTimer.snapshot().active());
    }

    @Test
    void customFusedCoordinatorAcceptsExperimentChakraConfidence() {
        var fusedTimer = new CooldownTimer(
                new CooldownRule("huoying", "substitution", 15_000, 0.8, 1_000), now::get);
        var fused = RecognitionCoordinator.fused(
                fusedTimer,
                new OfflineRecognitionProfile(0.8, 0.8, 2, 250),
                new ChakraRule(0.45, 0.04, 500));

        var first = fused.accept(new FrameObservation(1, 700, "", 0, 0.95),
                new ChakraObservation(1, 700, 1.0, 0.45));
        var second = fused.accept(new FrameObservation(1, 710, "", 0, 0.95),
                new ChakraObservation(1, 710, 0.75, 0.45));

        assertEquals(ChakraTracker.Decision.INITIALIZED, first.chakraDecision());
        assertEquals(ChakraTracker.Decision.DECREASED, second.chakraDecision());
        assertEquals(STARTED, second.substitutionDecision());
        assertTrue(fusedTimer.snapshot().active());
    }
}
