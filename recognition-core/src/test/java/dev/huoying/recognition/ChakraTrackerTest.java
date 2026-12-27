package dev.huoying.recognition;

import org.junit.jupiter.api.Test;

import static dev.huoying.recognition.ChakraTracker.Decision.*;
import static org.junit.jupiter.api.Assertions.*;

class ChakraTrackerTest {
    private final ChakraTracker tracker = new ChakraTracker(new ChakraRule(0.8, 0.1, 500));

    @Test
    void reportsStableUpdatesAndMeaningfulDrops() {
        assertEquals(INITIALIZED, tracker.observe(new ChakraObservation(1, 100, 0.90, 0.9)));
        assertEquals(UPDATED, tracker.observe(new ChakraObservation(1, 200, 0.84, 0.9)));
        assertEquals(DECREASED, tracker.observe(new ChakraObservation(1, 300, 0.70, 0.9)));
        assertEquals(0.70, tracker.snapshot().fillRatio(), 1e-9);
    }

    @Test
    void filtersLowConfidenceOldSamplesAndNewRounds() {
        assertEquals(LOW_CONFIDENCE, tracker.observe(new ChakraObservation(1, 100, 0.9, 0.7)));
        assertEquals(INITIALIZED, tracker.observe(new ChakraObservation(1, 100, 0.9, 0.9)));
        assertEquals(OUT_OF_ORDER, tracker.observe(new ChakraObservation(1, 100, 0.5, 0.9)));
        assertEquals(STALE, tracker.observe(new ChakraObservation(1, 700, 0.5, 0.9)));
        tracker.nextRound();
        assertEquals(WRONG_ROUND, tracker.observe(new ChakraObservation(1, 800, 0.4, 0.9)));
        assertEquals(INITIALIZED, tracker.observe(new ChakraObservation(2, 800, 0.4, 0.9)));
    }
}
