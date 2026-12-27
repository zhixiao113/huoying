package dev.huoying.recognition;

import java.util.Objects;

/**
 * Tracks the opponent's visible chakra bar and reports meaningful decreases.
 * It stores only local state and is suitable for offline use.
 */
public final class ChakraTracker {
    public enum Decision {
        INITIALIZED, UPDATED, DECREASED, LOW_CONFIDENCE, WRONG_ROUND,
        OUT_OF_ORDER, STALE, RESET
    }

    public record Snapshot(long round, double fillRatio, double decrease,
                           long capturedAtMs, boolean initialized) {
        public Snapshot {
            if (round < 1) throw new IllegalArgumentException("round must be positive");
            if (!Double.isFinite(fillRatio) || fillRatio < 0 || fillRatio > 1) {
                throw new IllegalArgumentException("fillRatio must be in [0, 1]");
            }
            if (!Double.isFinite(decrease) || decrease < 0 || decrease > 1) {
                throw new IllegalArgumentException("decrease must be in [0, 1]");
            }
        }
    }

    private final ChakraRule rule;
    private long round = 1;
    private double fillRatio;
    private double lastDecrease;
    private long capturedAtMs;
    private boolean initialized;

    public ChakraTracker() {
        this(ChakraRule.initial());
    }

    public ChakraTracker(ChakraRule rule) {
        this.rule = Objects.requireNonNull(rule, "rule");
    }

    public synchronized Decision observe(ChakraObservation observation) {
        Objects.requireNonNull(observation, "observation");
        if (observation.round() != round) return Decision.WRONG_ROUND;
        if (observation.confidence() < rule.minConfidence()) return Decision.LOW_CONFIDENCE;
        if (initialized && observation.capturedAtMs() <= capturedAtMs) return Decision.OUT_OF_ORDER;
        if (initialized && observation.capturedAtMs() - capturedAtMs > rule.maxSampleGapMs()) {
            fillRatio = observation.fillRatio();
            lastDecrease = 0;
            capturedAtMs = observation.capturedAtMs();
            return Decision.STALE;
        }

        double decrease = initialized ? fillRatio - observation.fillRatio() : 0;
        lastDecrease = Math.max(0, decrease);
        fillRatio = observation.fillRatio();
        capturedAtMs = observation.capturedAtMs();
        if (!initialized) {
            initialized = true;
            return Decision.INITIALIZED;
        }
        return decrease >= rule.minDrop() ? Decision.DECREASED : Decision.UPDATED;
    }

    public synchronized Snapshot snapshot() {
        return new Snapshot(round, fillRatio, lastDecrease, capturedAtMs, initialized);
    }

    public synchronized void nextRound() {
        round++;
        fillRatio = 0;
        lastDecrease = 0;
        capturedAtMs = 0;
        initialized = false;
    }
}
