package dev.huoying.capture;

import dev.huoying.recognition.BattleEvidence;
import dev.huoying.recognition.ChakraRule;
import dev.huoying.recognition.ChakraObservation;
import dev.huoying.recognition.ChakraTracker;
import dev.huoying.recognition.FrameObservation;
import dev.huoying.recognition.NinjaCatalog;
import dev.huoying.recognition.NinjaName;
import dev.huoying.recognition.RecognitionCoordinator;
import dev.huoying.timer.CooldownRule;
import dev.huoying.timer.CooldownTimer;

import java.nio.ByteBuffer;
import java.util.function.LongSupplier;

/** Single-worker, single-projection experiment. Never retains an image or its buffer. */
public final class CandidateCaptureSession {
    public static final int COOLDOWN_MS = 15_000;
    public enum PlayerSide { LEFT, RIGHT }
    private final int width;
    private final int height;
    private AdaptiveChakraReader hud;
    private OpponentPortrait portrait;
    private int hudWidth, hudHeight, hudLeft, hudTop;
    private long resumeAt;
    private final HealthBar health;
    private final NinjaCatalog catalog;
    private final BattleClock clock = new BattleClock();
    private boolean ended;
    private long round = 1;
    public record NameBand(int left, int top, int width, int height, boolean enemyLeft) {}
    private final boolean enemyLeft;
    private boolean previousCross;
    private boolean defeated;
    private int clearFrames;
    private final RecognitionCoordinator coordinator;
    private final CooldownTimer timer;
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
    private long lastReadMs = -1;
    private int confirmedSlots = -1;
    private long lastConfirmedMs = -1;
    private long timeRejections;
    private long healthDrops;
    private long whiteTrails;
    private boolean previousTrail;
    public record Stats(long hudFrames, int lastSlots, long singleDrops, int lastDropTo,
                        long cooldownSkips, long starts, long timeRejections,
                        RecognitionCoordinator.Outcome outcome, long longestHudRun,
                        int firstSlotX, int slotY, int spacing, long deadlineMs, long lastReadMs,
                        int confirmedSlots, long lastConfirmedMs, boolean defeated, long missingSince,
                        long round, NinjaName fighter, BattleEvidence battle, NameBand nameBand,
                        long healthDrops, long whiteTrails, int benchDefeats) {
        public boolean timedOut() { return battle.seconds() == 0; }

        public boolean leftBattle(long now) {
            return timedOut() || missingSince >= 0 && now - missingSince >= EXIT_GRACE_MS;
        }

        public long reminderDeadline() {
            return !timedOut() && missingSince < 0 ? deadlineMs : 0;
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
        this(width, height, elapsedMs, playerSide, NinjaCatalog.production());
    }

    CandidateCaptureSession(int width, int height, LongSupplier elapsedMs, PlayerSide playerSide,
                            NinjaCatalog catalog) {
        this.width = width;
        this.height = height;
        enemyLeft = java.util.Objects.requireNonNull(playerSide) == PlayerSide.RIGHT;
        this.catalog = catalog;
        health = new HealthBar(enemyLeft);
        double confidence = CandidateChakraAnalyzer.CANDIDATE_CONFIDENCE;
        timer = new CooldownTimer(new CooldownRule("huoying", "substitution", COOLDOWN_MS,
                confidence, 1_000), elapsedMs);
        coordinator = RecognitionCoordinator.withNinjaRules(timer,
                new ChakraRule(confidence, 0.25, MAX_SAMPLE_GAP_MS), catalog);
    }

    public NinjaCatalog.Status ninjaStatus() {
        return coordinator.ninjaStatus();
    }

    private void updateViewport(BattleViewport view, long capturedAtMs) {
        if (view != null && (hudWidth != view.width() || hudHeight != view.height()
                || hudLeft != view.left() || hudTop != view.top())) {
            if (hud != null) {
                // Counts from different crops must never form a one-slot event.
                resumeAt = capturedAtMs + MAX_SAMPLE_GAP_MS;
                previousCross = false;
                battleX = -1;
                health.reset();
                clock.reset();
            }
            hudWidth = view.width();
            hudHeight = view.height();
            hudLeft = view.left();
            hudTop = view.top();
            hud = null;
        }
        if (hud == null) {
            if (hudWidth == 0) {
                hudWidth = width;
                hudHeight = height;
            }
            hud = new AdaptiveChakraReader(hudWidth, hudHeight, enemyLeft);
            portrait = new OpponentPortrait(hudWidth, hudHeight, enemyLeft);
        }
    }

    /** capturedAtMs is sampled on acquisition, from the same clock supplied to the timer. */
    public Stats submit(ByteBuffer plane, int rowStride, int pixelStride, long capturedAtMs) {
        return submit(plane, rowStride, pixelStride, capturedAtMs, null);
    }

    public Stats submit(ByteBuffer plane, int rowStride, int pixelStride, long capturedAtMs,
                        NinjaName confirmedName) {
        if (capturedAtMs <= lastFrameMs) throw new IllegalArgumentException("non-increasing timestamp");
        RgbaFrameCopier.validateLayout(plane, width, height, rowStride, pixelStride);
        var view = BattleViewport.locate(plane, width, height, rowStride, pixelStride);
        updateViewport(view, capturedAtMs);
        ByteBuffer visible = plane;
        if (hudLeft != 0 || hudTop != 0) {
            visible = plane.duplicate();
            visible.position(plane.position() + hudTop * rowStride + hudLeft * pixelStride);
        }
        var reading = capturedAtMs < resumeAt ? null
                : hud.read(visible, rowStride, pixelStride, capturedAtMs);
        boolean gap = capturedAtMs - lastFrameMs > MAX_SAMPLE_GAP_MS;
        boolean crossed = portrait.crossed(visible, rowStride, pixelStride);
        boolean bars = VersusNameMatcher.healthBars(visible, hudWidth, hudHeight, rowStride, pixelStride);
        int seconds = (battleSeen || bars) && !defeated && !crossed ? clock.read(view, capturedAtMs) : -1;
        if (seconds == 0 && !ended) {
            ended = true;
            round++;
            confirmedSlots = lastSlots = -1;
            lastConfirmedMs = lastReadMs = -1;
        }
        int x = hudLeft + hud.firstSlotX();
        int y = hudTop + (int) Math.round(hud.location().centerY() * hudHeight);
        // A menu banner can look like four lit diamonds after the adaptive search
        // moves away from the actual row. Only health bars can confirm a distant row.
        // Allow horizontal recentering by roughly one row width.
        boolean sameRow = battleX < 0 || (Math.abs(x - battleX) <= width * 0.055
                && Math.abs(y - battleY) <= height * 0.02);
        if (bars || crossed || seconds > 0 || (reading != null && sameRow)) {
            missingSince = -1;
            if (bars || crossed) battleSeen = true;
        } else if (battleSeen && missingSince < 0) {
            missingSince = capturedAtMs;
        }
        if (missingSince >= 0) reading = null;
        if (crossed && previousCross && !gap && !defeated && !ended) {
            defeated = true;
            round++;
            confirmedSlots = lastSlots = -1;
            lastConfirmedMs = lastReadMs = -1;
        }
        previousCross = crossed;
        if (gap || crossed || reading == null) clearFrames = 0;
        if (defeated && !crossed && reading != null && ++clearFrames >= 3) defeated = false;
        NameBand band = null;
        BattleEvidence battle;
        if (ended || defeated || crossed || missingSince >= 0) {
            reading = null;
            health.reset();
            if (ended || defeated) clock.reset();
            battle = ended ? new BattleEvidence(0, -1, BattleEvidence.Health.UNREADABLE) : BattleEvidence.UNKNOWN;
        } else {
            // No health measurement, OCR dependency or repositioning for the base rule.
            var fighter = coordinator.fighter() == null ? confirmedName : coordinator.fighter();
            var status = catalog.status(fighter);
            battle = status == NinjaCatalog.Status.MATCHED ? health.read(view, seconds, capturedAtMs)
                    : new BattleEvidence(seconds, -1, BattleEvidence.Health.UNREADABLE);
            if (battleSeen && status == NinjaCatalog.Status.UNCONFIRMED && health.locate(view)) {
                int outer = Math.max(0, health.origin() - view.scale(12));
                int span = Math.min(view.width()/2 - view.scale(110) - outer, view.scale(900));
                int top = Math.max(0, health.center() - view.scale(59));
                if (span > 0) band = new NameBand(view.left() + (enemyLeft ? outer : view.width()-outer-span),
                        view.top()+top, span, view.scale(44), enemyLeft);
            }
        }
        // Preserve short-lived evidence between diagnostic screen refreshes.
        if (battle.health() == BattleEvidence.Health.DECREASED) healthDrops++;
        if (health.whiteTrail() && !previousTrail) whiteTrails++;
        previousTrail = health.whiteTrail();
        // Only pass stable counts to the tracker. One-frame flicker and intermediate
        // counts during multi-slot spends must not become the baseline or a drop.
        int slots = reading == null ? -1 : (int) Math.round(reading.fillRatio() * 4);
        boolean stable = !gap && slots >= 0 && slots == previousSlots;
        // A new round clears both the timer and the previous fighter's drop baseline.
        var frame = new FrameObservation(round, capturedAtMs, "", 0, 0);
        var outcome = coordinator.acceptCapture(frame, stable ? new ChakraObservation(
                round, capturedAtMs, reading.fillRatio(), reading.confidence()) : null,
                ended || defeated || crossed || missingSince >= 0 ? null : confirmedName, battle,
                stable ? lastFrameMs : capturedAtMs);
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
            case STARTED -> starts++;
            case ALREADY_ACTIVE -> cooldownSkips++;
            case FUTURE, STALE -> timeRejections++;
            default -> { }
        }
        lastFrameMs = capturedAtMs;
        var roi = hud.location();
        boolean live = !ended && !defeated && !crossed && missingSince < 0
                && (lastConfirmedMs == capturedAtMs || seconds > 0);
        int benchDefeats = portrait.benchDefeats(visible, rowStride, pixelStride, capturedAtMs, live);
        return new Stats(hudFrames, lastSlots, singleDrops, lastDropTo, cooldownSkips,
                starts, timeRejections, outcome, longestHudRun,
                x, y,
                (int) Math.round(roi.horizontalSpacing() * hudWidth), timer.deadlineMs(), lastReadMs,
                confirmedSlots, lastConfirmedMs, defeated, missingSince, round, coordinator.fighter(), battle, band,
                healthDrops, whiteTrails, benchDefeats);
    }
}
