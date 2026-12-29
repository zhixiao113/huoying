package dev.huoying.recognition;

import dev.huoying.timer.CooldownTimer;

import java.util.Objects;

/**
 * Connects frame-level offline recognition to the timer state machine.
 * It contains no Android, network, OCR, or input-injection dependency.
 */
public final class RecognitionCoordinator {
    public record Outcome(
            boolean opponentAccepted,
            CooldownTimer.Decision substitutionDecision,
            ChakraTracker.Decision chakraDecision,
            CooldownTimer.Snapshot snapshot) {
        public Outcome {
            Objects.requireNonNull(substitutionDecision, "substitutionDecision");
            Objects.requireNonNull(snapshot, "snapshot");
        }
    }

    private enum Mode { VISUAL, FUSED, SINGLE_SLOT }

    private final Mode mode;
    private final CooldownTimer timer;
    private final OfflineRecognitionProfile profile;
    private final ChakraTracker chakra;
    private final SubstitutionFusion fusion;
    private long lastFrameMs = -1;
    private int consecutiveHighFrames;
    private long lastHighFrameMs = Long.MIN_VALUE;
    private boolean armed = true;
    private long trackedRound;

    /** Legacy visual-only mode, also used as the comparison in offline evaluation. */
    public RecognitionCoordinator(CooldownTimer timer, OfflineRecognitionProfile profile) {
        this(timer, profile, Mode.VISUAL, ChakraRule.initial());
    }

    /** Each accepted decrease of exactly one of the four opponent slots is a substitution. */
    public static RecognitionCoordinator singleSlot(CooldownTimer timer, ChakraRule rule) {
        return new RecognitionCoordinator(timer, OfflineRecognitionProfile.initial(), Mode.SINGLE_SLOT, rule);
    }

    public static RecognitionCoordinator fused(CooldownTimer timer, OfflineRecognitionProfile profile) {
        return fused(timer, profile, ChakraRule.initial());
    }

    /**
     * Creates a fused coordinator with device-specific chakra confidence and sampling rules.
     * The default factory keeps the conservative initial rule for existing callers.
     */
    public static RecognitionCoordinator fused(CooldownTimer timer, OfflineRecognitionProfile profile,
                                               ChakraRule chakraRule) {
        return new RecognitionCoordinator(timer, profile, Mode.FUSED, chakraRule);
    }

    private RecognitionCoordinator(CooldownTimer timer, OfflineRecognitionProfile profile,
                                   Mode mode, ChakraRule chakraRule) {
        this.mode = mode;
        this.fusion = mode == Mode.FUSED ? new SubstitutionFusion() : null;
        this.timer = Objects.requireNonNull(timer, "timer");
        this.profile = Objects.requireNonNull(profile, "profile");
        this.chakra = new ChakraTracker(Objects.requireNonNull(chakraRule, "chakraRule"));
        this.trackedRound = timer.snapshot().round();
    }

    public Outcome accept(FrameObservation frame) {
        return accept(frame, null);
    }

    public synchronized Outcome accept(FrameObservation frame, ChakraObservation reading) {
        Objects.requireNonNull(frame, "frame");
        if (reading != null && (reading.round() != frame.round() || reading.capturedAtMs() != frame.capturedAtMs())) {
            throw new IllegalArgumentException("chakra and visual evidence must belong to the same frame");
        }
        if (frame.round() < trackedRound) {
            return new Outcome(false, CooldownTimer.Decision.WRONG_ROUND, ChakraTracker.Decision.WRONG_ROUND, timer.snapshot());
        }
        if (frame.capturedAtMs() > timer.nowMs()) {
            return new Outcome(false, CooldownTimer.Decision.FUTURE, ChakraTracker.Decision.RESET, timer.snapshot());
        }
        while (frame.round() > trackedRound) nextRound();
        if (frame.capturedAtMs() <= lastFrameMs) {
            return new Outcome(false, CooldownTimer.Decision.DUPLICATE_OR_OUT_OF_ORDER,
                    reading == null ? ChakraTracker.Decision.RESET : ChakraTracker.Decision.OUT_OF_ORDER, timer.snapshot());
        }
        lastFrameMs = frame.capturedAtMs();
        var chakraDecision = reading == null ? ChakraTracker.Decision.RESET : chakra.observe(reading);

        boolean opponentAccepted = false;
        if (frame.round() == trackedRound
                && frame.opponentConfidence() >= profile.minOpponentConfidence()
                && !frame.opponentName().isBlank()) {
            opponentAccepted = timer.identifyOpponent(frame.round(), frame.opponentName());
        }

        if (mode == Mode.SINGLE_SLOT) {
            var decision = CooldownTimer.Decision.LOW_CONFIDENCE;
            if (chakraDecision == ChakraTracker.Decision.DECREASED
                    && chakra.snapshot().decrease() == 0.25 && reading.fillRatio() * 4 % 1 == 0) {
                decision = timer.observe(new CooldownTimer.Event(frame.round(), frame.capturedAtMs(),
                        CooldownTimer.Side.OPPONENT, reading.confidence()));
            }
            return new Outcome(opponentAccepted, decision, chakraDecision, timer.snapshot());
        }

        CooldownTimer.Event onset = null;
        boolean high = frame.substitutionConfidence() >= profile.minSubstitutionConfidence();
        if (!high) {
            consecutiveHighFrames = 0;
            lastHighFrameMs = Long.MIN_VALUE;
            armed = true;
        } else if (armed) {
            if (lastHighFrameMs == Long.MIN_VALUE
                    || frame.capturedAtMs() - lastHighFrameMs <= profile.maxFrameGapMs()) {
                consecutiveHighFrames++;
            } else {
                consecutiveHighFrames = 1;
            }
            lastHighFrameMs = frame.capturedAtMs();
            if (consecutiveHighFrames >= profile.consecutiveFrames()) {
                onset = new CooldownTimer.Event(
                        frame.round(), frame.capturedAtMs(), CooldownTimer.Side.OPPONENT,
                        frame.substitutionConfidence());
                armed = false;
                consecutiveHighFrames = 0;
            }
        }
        var event = fusion == null ? onset : fusion.update(lastFrameMs, onset, chakraDecision, chakra.snapshot());
        var decision = event == null ? CooldownTimer.Decision.LOW_CONFIDENCE : timer.observe(event);
        return new Outcome(opponentAccepted, decision, chakraDecision, timer.snapshot());
    }

    public synchronized ChakraTracker.Snapshot chakraSnapshot() {
        return chakra.snapshot();
    }

    public synchronized void correct(long remainingMs) {
        timer.correct(remainingMs);
        resetEvidence();
        lastFrameMs = Math.max(lastFrameMs, timer.nowMs());
    }

    public synchronized void nextRound() {
        timer.nextRound();
        chakra.nextRound();
        trackedRound = timer.snapshot().round();
        lastFrameMs = -1;
        resetEvidence();
    }

    private void resetEvidence() {
        consecutiveHighFrames = 0;
        lastHighFrameMs = Long.MIN_VALUE;
        armed = true;
        if (fusion != null) fusion.reset();
    }
}
