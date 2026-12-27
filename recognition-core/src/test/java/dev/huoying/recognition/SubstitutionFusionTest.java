package dev.huoying.recognition;

import dev.huoying.timer.CooldownRule;
import dev.huoying.timer.CooldownTimer;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static dev.huoying.timer.CooldownTimer.Decision.*;
import static org.junit.jupiter.api.Assertions.*;

class SubstitutionFusionTest {
    private final AtomicLong clock = new AtomicLong();
    private final CooldownTimer timer = new CooldownTimer(
            new CooldownRule("huoying", "substitution", 15_000, 0.85, 1_000), clock::get);
    private final RecognitionCoordinator coordinator = RecognitionCoordinator.fused(
            timer, OfflineRecognitionProfile.initial());

    private CooldownTimer.Decision frame(long t, double visual, Double ratio) {
        clock.set(t);
        long round = timer.snapshot().round();
        return coordinator.accept(new FrameObservation(round, t, "", 0, visual),
                ratio == null ? null : new ChakraObservation(round, t, ratio, 0.95)).substitutionDecision();
    }

    @Test
    void isolatedVisualsAndResourceChangesCannotStartTimer() {
        frame(0, 1, null);
        assertEquals(LOW_CONFIDENCE, frame(30, 1, null));
        frame(500, 0, 1.0);
        frame(530, 1, 1.0);
        assertEquals(LOW_CONFIDENCE, frame(560, 1, 1.0));
        assertEquals(LOW_CONFIDENCE, frame(900, 0, 0.75));
        frame(930, 1, 0.75);
        assertEquals(LOW_CONFIDENCE, frame(960, 0, 0.75));
        assertFalse(timer.snapshot().active());
    }

    @Test
    void pairsDropThenVisualAtInclusiveBoundaryAndUsesEarlierEvidence() {
        frame(0, 0, 1.0);
        frame(100, 0, 0.75);
        frame(300, 0.95, null);
        assertEquals(STARTED, frame(350, 0.95, null));
        assertEquals(14_750, timer.snapshot().remainingMs());
        frame(360, 0, null);
        frame(370, 1, null);
        assertEquals(LOW_CONFIDENCE, frame(380, 1, null));
    }

    @Test
    void visualCanLeadDropButCannotBeReused() {
        frame(0, 1, 0.75);
        frame(40, 1, 0.75);
        assertEquals(STARTED, frame(140, 0, 0.5));
        assertEquals(LOW_CONFIDENCE, frame(180, 0, 0.25));
        assertEquals(14_860, timer.snapshot().remainingMs());
    }

    @Test
    void cannotPairBeyondWindowInEitherOrder() {
        frame(0, 0, 1.0);
        frame(40, 0, 0.75);
        frame(260, 1, 0.75);
        assertEquals(LOW_CONFIDENCE, frame(291, 1, 0.75));
        assertEquals(LOW_CONFIDENCE, frame(542, 0, 0.5));
    }

    @Test
    void ignoresMinorJitterLargeSpendsAndRebounds() {
        frame(0, 1, 1.0);
        assertEquals(LOW_CONFIDENCE, frame(30, 1, 0.94));
        frame(400, 0, 1.0);
        frame(430, 1, 1.0);
        assertEquals(LOW_CONFIDENCE, frame(460, 1, 0.5));
        frame(800, 0, 0.25);
        frame(830, 1, 0.5);
        assertEquals(LOW_CONFIDENCE, frame(860, 1, 0.5));
    }

    @Test
    void freshReliableBaselineRequired() {
        frame(0, 1, 1.0);
        clock.set(40);
        var low = coordinator.accept(new FrameObservation(1, 40, "", 0, 1),
                new ChakraObservation(1, 40, 0.75, 0.45));
        assertEquals(ChakraTracker.Decision.LOW_CONFIDENCE, low.chakraDecision());
        assertEquals(LOW_CONFIDENCE, frame(70, 0, 0.75));
        frame(500, 1, null);
        assertEquals(LOW_CONFIDENCE, frame(530, 1, 0.5));
        frame(900, 0, 0.5);
        frame(1400, 1, null);
        assertEquals(LOW_CONFIDENCE, frame(1450, 1, 0.25));
    }

    @Test
    void repeatedOutOfOrderAndFutureSamplesCannotBuildAVisualStreak() {
        frame(100, 1, 1.0);
        assertEquals(DUPLICATE_OR_OUT_OF_ORDER, frame(100, 1, 0.75));
        assertEquals(DUPLICATE_OR_OUT_OF_ORDER, frame(90, 1, 0.75));
        assertEquals(FUTURE, coordinator.accept(new FrameObservation(1, 500, "", 0, 1)).substitutionDecision());
        assertEquals(STARTED, frame(130, 1, 0.75));
    }

    @Test
    void correctionAndRoundChangeClearPendingEvidence() {
        frame(0, 0, 1.0);
        frame(10, 0, 0.75);
        coordinator.correct(0);
        frame(20, 1, 0.75);
        assertEquals(LOW_CONFIDENCE, frame(30, 1, 0.75));
        coordinator.nextRound();
        assertFalse(coordinator.chakraSnapshot().initialized());
        frame(40, 0, 1.0);
        assertEquals(LOW_CONFIDENCE, frame(50, 0, 0.75));
        frame(60, 1, 0.75);
        assertEquals(STARTED, frame(70, 1, 0.75));
    }

    @Test
    void mismatchedSamplesAreRejectedBeforeAnyMutation() {
        assertThrows(IllegalArgumentException.class, () -> coordinator.accept(
                new FrameObservation(1, 0, "A", 1, 1), new ChakraObservation(1, 1, 1, 1)));
        assertTrue(timer.snapshot().opponent().isEmpty());
    }
}
