package dev.huoying.timer;

import java.util.Objects;
import java.util.function.LongSupplier;

/** One local countdown per ability and match. No polling thread or platform API required. */
public final class CooldownTimer {
    public enum Side { OPPONENT, SELF, UNKNOWN }
    public enum Decision {
        STARTED, WRONG_ROUND, NOT_OPPONENT, LOW_CONFIDENCE, FUTURE, STALE,
        DUPLICATE_OR_OUT_OF_ORDER, ALREADY_ACTIVE
    }

    /** Stamp each frame with its round and local monotonic time before running recognition. */
    public record Event(long round, long observedAtMs, Side side, double confidence) {
        public Event {
            Objects.requireNonNull(side, "side");
            if (!Double.isFinite(confidence) || confidence < 0 || confidence > 1) {
                throw new IllegalArgumentException("confidence must be in [0, 1]");
            }
        }
    }

    /** An empty opponent means that recognition has not identified the opponent. */
    public record Snapshot(long round, String opponent, long remainingMs, boolean active) {}

    private final CooldownRule rule;
    private final LongSupplier clockMs;
    private long round = 1;
    private String opponent = "";
    private long anchorMs;
    private long intervalMs;
    private Long lastEventMs;

    public CooldownTimer(CooldownRule rule) {
        this(rule, () -> System.nanoTime() / 1_000_000L);
    }

    public CooldownTimer(CooldownRule rule, LongSupplier clockMs) {
        this.rule = Objects.requireNonNull(rule, "rule");
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
    }

    public long nowMs() {
        return clockMs.getAsLong();
    }

    public synchronized Decision observe(Event event) {
        if (event.round() != round) return Decision.WRONG_ROUND;
        if (event.side() != Side.OPPONENT) return Decision.NOT_OPPONENT;
        if (event.confidence() < rule.minConfidence()) return Decision.LOW_CONFIDENCE;

        long at = event.observedAtMs();
        long now = nowMs();
        if (at > now) return Decision.FUTURE;
        long age = now - at;
        if (age < 0 || age > rule.maxEventAgeMs()) return Decision.STALE;
        if (lastEventMs != null && at <= lastEventMs) return Decision.DUPLICATE_OR_OUT_OF_ORDER;

        lastEventMs = at;
        // A frame captured during the previous cooldown may arrive after it expires.
        if (remainingAt(at) > 0) return Decision.ALREADY_ACTIVE;
        anchorMs = at;
        intervalMs = rule.durationMs();
        return Decision.STARTED;
    }

    /** Set to the full duration for a manual start, or zero to cancel a false detection. */
    public synchronized void correct(long remainingMs) {
        if (remainingMs < 0 || remainingMs > rule.durationMs()) {
            throw new IllegalArgumentException("Remaining time is outside the cooldown interval");
        }
        anchorMs = nowMs();
        intervalMs = remainingMs;
        lastEventMs = anchorMs;
    }

    /** Synchronous manual correction. Use identifyOpponent for asynchronous recognition. */
    public synchronized void setOpponent(String name) {
        opponent = Objects.requireNonNull(name, "name").trim();
    }

    public synchronized boolean identifyOpponent(long capturedRound, String name) {
        if (capturedRound != round || name == null || name.isBlank() || !opponent.isEmpty()) return false;
        opponent = name.trim();
        return true;
    }

    public synchronized void nextRound() {
        round++;
        opponent = "";
        intervalMs = 0;
        lastEventMs = null;
    }

    public synchronized Snapshot snapshot() {
        long remaining = remainingAt(nowMs());
        return new Snapshot(round, opponent, remaining, remaining > 0);
    }

    /** Absolute end time, including when confirmation arrived after the observed event. */
    public synchronized long deadlineMs() {
        return intervalMs == 0 ? 0 : anchorMs + intervalMs;
    }

    private long remainingAt(long timeMs) {
        if (intervalMs == 0) return 0;
        return Math.max(0, intervalMs - (timeMs - anchorMs));
    }
}
