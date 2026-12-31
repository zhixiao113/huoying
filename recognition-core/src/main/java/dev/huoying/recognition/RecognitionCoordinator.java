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
    private final NinjaCatalog catalog;
    private final long maxSampleGapMs;
    private NinjaName fighter;
    private NinjaRule rule;
    private long lastReadingMs = -1;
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

    /** Only the capture path opts into fighter-specific decisions. */
    public static RecognitionCoordinator withNinjaRules(CooldownTimer timer, ChakraRule rule, NinjaCatalog catalog) {
        return new RecognitionCoordinator(timer, OfflineRecognitionProfile.initial(), Mode.SINGLE_SLOT, rule,
                Objects.requireNonNull(catalog));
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
        this(timer, profile, mode, chakraRule, null);
    }

    private RecognitionCoordinator(CooldownTimer timer, OfflineRecognitionProfile profile,
                                   Mode mode, ChakraRule chakraRule, NinjaCatalog catalog) {
        this.catalog = catalog;
        this.maxSampleGapMs = chakraRule.maxSampleGapMs();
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

    public Outcome accept(FrameObservation frame, ChakraObservation reading) {
        return accept(frame, reading, null);
    }

    /** A missing name means no fresh identification. Only a new round replaces a confirmed fighter. */
    public synchronized Outcome accept(FrameObservation frame, ChakraObservation reading, NinjaName confirmedName) {
        return accept(frame, reading, confirmedName, BattleEvidence.UNKNOWN);
    }

    public synchronized Outcome accept(FrameObservation frame, ChakraObservation reading, NinjaName confirmedName,
                                       BattleEvidence battle) {
        return acceptCapture(frame, reading, confirmedName, battle, frame.capturedAtMs());
    }

    /** Keep the tracker on confirmation time. Only a confirmed pair can date a drop to the preceding frame. */
    public synchronized Outcome acceptCapture(FrameObservation frame, ChakraObservation reading,
                                              NinjaName confirmedName, BattleEvidence battle, long firstSeenMs) {
        Objects.requireNonNull(battle);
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
        if (firstSeenMs != frame.capturedAtMs() && (mode != Mode.SINGLE_SLOT || reading == null
                || firstSeenMs < 0 || firstSeenMs != lastFrameMs
                || frame.capturedAtMs() - firstSeenMs > maxSampleGapMs)) {
            throw new IllegalArgumentException("first sighting must be the previous frame of this round");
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
            var event = interpretChakra(confirmedName, reading, chakraDecision, battle, firstSeenMs);
            var decision = event == null ? CooldownTimer.Decision.LOW_CONFIDENCE : timer.observe(event);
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

    private CooldownTimer.Event interpretChakra(NinjaName confirmedName, ChakraObservation reading,
                                                ChakraTracker.Decision decision, BattleEvidence battle, long firstSeenMs) {
        if (catalog != null && fighter == null && confirmedName != null) {
            fighter = confirmedName;
            rule = catalog.newRule(fighter);
        }
        CooldownTimer.Event drop = null;
        if (decision == ChakraTracker.Decision.DECREASED
                && chakra.snapshot().decrease() == 0.25 && reading.fillRatio() * 4 % 1 == 0) {
            drop = new CooldownTimer.Event(trackedRound, firstSeenMs, CooldownTimer.Side.OPPONENT, reading.confidence());
        }
        if (rule == null) return drop;

        if (lastReadingMs >= 0 && lastFrameMs - lastReadingMs > maxSampleGapMs) {
            rule.discardEvidence();
            lastReadingMs = -1;
        }
        boolean valid = reading != null && decision != ChakraTracker.Decision.LOW_CONFIDENCE;
        if (valid) lastReadingMs = lastFrameMs;
        var result = rule.observe(new NinjaRule.Sample(lastFrameMs, valid ? reading : null, decision, drop, battle));
        // With a separately confirmed hit, a pair straddling expiry can represent
        // the next substitution. Never move an earlier pending spend past expiry.
        if (result != null && result == drop && rule.allowExpiryOverlap()) {
            long expiry = timer.deadlineMs();
            if (firstSeenMs < expiry && expiry <= lastFrameMs && lastFrameMs - firstSeenMs <= 50) {
                return new CooldownTimer.Event(result.round(), expiry, result.side(), result.confidence());
            }
        }
        return result;
    }

    public synchronized ChakraTracker.Snapshot chakraSnapshot() {
        return chakra.snapshot();
    }

    public synchronized NinjaName fighter() { return fighter; }

    public synchronized NinjaCatalog.Status ninjaStatus() {
        return catalog == null ? NinjaCatalog.Status.EMPTY : catalog.status(fighter);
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
        fighter = null;
        rule = null;
        resetEvidence();
    }

    private void resetEvidence() {
        lastReadingMs = -1;
        if (rule != null) rule.discardEvidence();
        consecutiveHighFrames = 0;
        lastHighFrameMs = Long.MIN_VALUE;
        armed = true;
        if (fusion != null) fusion.reset();
    }
}
