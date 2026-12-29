package dev.huoying.capture;

import dev.huoying.recognition.ChakraRule;
import dev.huoying.recognition.ChakraObservation;
import dev.huoying.recognition.ChakraTracker;
import dev.huoying.recognition.FrameObservation;
import dev.huoying.recognition.RecognitionCoordinator;
import dev.huoying.timer.CooldownRule;
import dev.huoying.timer.CooldownTimer;

import java.nio.ByteBuffer;
import java.util.function.LongSupplier;

/** Single-worker, single-projection experiment. Never retains an image or its buffer. */
public final class CandidateCaptureSession {
    public static final int SAMPLE_MS = 33;
    public static final int COOLDOWN_MS = 15_000;
    public enum PlayerSide { LEFT, RIGHT }
    private final int width;
    private final int height;
    private final AdaptiveChakraReader hud;
    private final OpponentPortrait portrait;
    private long round = 1;
    private boolean previousCross;
    private boolean defeated;
    private int clearFrames;
    private final RecognitionCoordinator coordinator;
    private static final int MAX_SAMPLE_GAP_MS = 250;
    private static final int EXIT_GRACE_MS = 1_200;
    private long missingSince = -1;
    private boolean battleSeen;
    private int battleX = -1;
    private int battleY;
    private long lastFrameMs = -1;
    private int previousSlots = -1;
    private long hudFrames;
    private long hudRun;
    private long longestHudRun;
    private int lastSlots = -1;
    private long singleDrops;
    private int lastDropTo = -1;
    private long cooldownSkips;
    private long starts;
    private long deadlineMs;
    private long lastReadMs = -1;
    private int confirmedSlots = -1;
    private long lastConfirmedMs = -1;
    private long timeRejections;
    public record Stats(long hudFrames, int lastSlots, long singleDrops, int lastDropTo,
                        long cooldownSkips, long starts, long timeRejections,
                        RecognitionCoordinator.Outcome outcome, long longestHudRun,
                        int firstSlotX, int slotY, int spacing, long deadlineMs, long lastReadMs,
                        int confirmedSlots, long lastConfirmedMs, boolean defeated, long missingSince) {
        public boolean leftBattle(long now) {
            return missingSince >= 0 && now - missingSince >= EXIT_GRACE_MS;
        }

        public long reminderDeadline() {
            return missingSince < 0 ? deadlineMs : 0;
        }

        public long remainingMs(long now) {
            return leftBattle(now) ? 0 : Math.max(0, deadlineMs - now);
        }

        public int displaySlots(long now) {
            return now - lastConfirmedMs < 500 ? confirmedSlots : -1;
        }
    }

    public CandidateCaptureSession(int width, int height, LongSupplier elapsedMs) {
        this(width, height, elapsedMs, PlayerSide.LEFT);
    }

    public CandidateCaptureSession(int width, int height, LongSupplier elapsedMs, PlayerSide playerSide) {
        this.width = width;
        this.height = height;
        hud = new AdaptiveChakraReader(width, height, java.util.Objects.requireNonNull(playerSide) == PlayerSide.RIGHT);
        portrait = new OpponentPortrait(width, height, playerSide == PlayerSide.RIGHT);
        double confidence = CandidateChakraAnalyzer.CANDIDATE_CONFIDENCE;
        var timer = new CooldownTimer(new CooldownRule("huoying", "substitution", COOLDOWN_MS,
                confidence, 1_000), elapsedMs);
        coordinator = RecognitionCoordinator.singleSlot(timer,
                new ChakraRule(confidence, 0.25, MAX_SAMPLE_GAP_MS));
    }

    /** capturedAtMs is sampled on acquisition, from the same clock supplied to the timer. */
    public Stats submit(ByteBuffer plane, int rowStride, int pixelStride, long capturedAtMs) {
        if (capturedAtMs <= lastFrameMs) throw new IllegalArgumentException("non-increasing timestamp");
        var reading = hud.read(plane, rowStride, pixelStride, capturedAtMs);
        boolean gap = capturedAtMs - lastFrameMs > MAX_SAMPLE_GAP_MS;
        boolean crossed = portrait.crossed(plane, rowStride, pixelStride);
        boolean bars = VersusNameMatcher.healthBars(plane, width, height, rowStride, pixelStride);
        int x = hud.firstSlotX();
        int y = (int) Math.round(hud.location().centerY() * height);
        // A menu banner can look like four lit diamonds after the adaptive search
        // moves away from the actual row. Only health bars can confirm a distant row.
        // Allow horizontal recentering by roughly one row width.
        boolean sameRow = battleX < 0 || (Math.abs(x - battleX) <= width * 0.055
                && Math.abs(y - battleY) <= height * 0.02);
        if (bars || crossed || (reading != null && sameRow)) {
            missingSince = -1;
            if (bars || crossed) battleSeen = true;
        } else if (battleSeen && missingSince < 0) {
            missingSince = capturedAtMs;
        }
        if (missingSince >= 0) reading = null;
        if (crossed && previousCross && !gap && !defeated) {
            defeated = true;
            round++;
            deadlineMs = 0;
            confirmedSlots = lastSlots = -1;
            lastConfirmedMs = lastReadMs = -1;
        }
        previousCross = crossed;
        if (gap || crossed || reading == null) clearFrames = 0;
        if (defeated && !crossed && reading != null && ++clearFrames >= 3) defeated = false;
        if (defeated || crossed) reading = null;
        // Only pass stable counts to the tracker. One-frame flicker and intermediate
        // counts during multi-slot spends must not become the baseline or a drop.
        int slots = reading == null ? -1 : (int) Math.round(reading.fillRatio() * 4);
        boolean stable = !gap && slots >= 0 && slots == previousSlots;
        // A new round clears both the timer and the previous fighter's drop baseline.
        var frame = new FrameObservation(round, capturedAtMs, "", 0, 0);
        var outcome = coordinator.accept(frame, stable ? new ChakraObservation(
                round, capturedAtMs, reading.fillRatio(), reading.confidence()) : null);
        previousSlots = outcome.substitutionDecision() == CooldownTimer.Decision.FUTURE ? -1 : slots;
        if (stable && previousSlots >= 0) {
            battleSeen = true;
            if (battleX < 0 || bars) {
                battleX = x;
                battleY = y;
            }
            confirmedSlots = slots;
            lastConfirmedMs = capturedAtMs;
        }
        if (reading == null || gap) hudRun = 0;
        if (reading != null) {
            hudFrames++;
            lastReadMs = capturedAtMs;
            longestHudRun = Math.max(longestHudRun, ++hudRun);
            lastSlots = slots;
        }
        if (outcome.chakraDecision() == ChakraTracker.Decision.DECREASED
                && coordinator.chakraSnapshot().decrease() == 0.25) {
            singleDrops++;
            lastDropTo = slots;
        }
        switch (outcome.substitutionDecision()) {
            case STARTED -> {
                starts++;
                deadlineMs = capturedAtMs + COOLDOWN_MS;
            }
            case ALREADY_ACTIVE -> cooldownSkips++;
            case FUTURE, STALE -> timeRejections++;
            default -> { }
        }
        lastFrameMs = capturedAtMs;
        var roi = hud.location();
        return new Stats(hudFrames, lastSlots, singleDrops, lastDropTo, cooldownSkips,
                starts, timeRejections, outcome, longestHudRun,
                x, y,
                (int) Math.round(roi.horizontalSpacing() * width), deadlineMs, lastReadMs,
                confirmedSlots, lastConfirmedMs, defeated, missingSince);
    }
}
