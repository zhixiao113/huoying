package dev.huoying.recognition;

import dev.huoying.recognition.BattleEvidence.Health;
import dev.huoying.timer.CooldownTimer;

/** Both forms can spend one point on a skill without taking damage. */
final class BorutoMomoshikiRule implements NinjaRule {
    // Relative to the first frame of the spend, not its later two-frame confirmation.
    private static final int BEFORE_MS = 250;
    private static final int AFTER_MS = 120;
    // A substitution can follow the last strike of a combo by more than half a second.
    private static final int COMBO_MS = 650;
    // A large confirmed loss with a visible damage trail can launch the fighter.
    private static final int HEAVY_HIT_MS = 1600;
    private long heavyHitAt = -1;
    private double previousFill = -1;
    private boolean combo;
    private long damageAt = -1;
    private CooldownTimer.Event pending;
    private double remaining;

    @Override public boolean allowExpiryOverlap() { return true; }

    @Override public void discardEvidence() {
        damageAt = -1;
        heavyHitAt = -1;
        previousFill = -1;
        combo = false;
        pending = null;
    }

    @Override public CooldownTimer.Event observe(Sample sample) {
        long now = sample.capturedAtMs();
        var health = sample.battle().health();
        if (health == Health.UNREADABLE || sample.decision() == ChakraTracker.Decision.STALE) {
            discardEvidence();
            return null;
        }
        if (sample.decision() == ChakraTracker.Decision.DECREASED && sample.singleDrop() == null) {
            discardEvidence();
            return null;
        }
        if (sample.reading() != null) {
            double fill = sample.reading().fillRatio();
            if (previousFill >= 0 && fill > previousFill) heavyHitAt = -1;
            previousFill = fill;
        }
        if (pending != null && (now - pending.observedAtMs() > AFTER_MS
                || sample.reading() != null && sample.reading().fillRatio() != remaining)) {
            pending = null;
        }
        if (health == Health.DECREASED) {
            combo = damageAt >= 0 && now - damageAt <= COMBO_MS;
            damageAt = now;
            if (sample.battle().heavyHit()) heavyHitAt = now;
        }
        if (sample.singleDrop() != null) {
            pending = sample.singleDrop();
            remaining = sample.reading().fillRatio();
        }
        // An unstable count may be the first frame of the next spend. Keep the hit
        // until we can attribute it to a stable count instead of timing the prior skill.
        if (pending == null || damageAt < 0 || sample.reading() == null) return null;
        long offset = damageAt - pending.observedAtMs();
        boolean recentHeavyHit = heavyHitAt >= 0 && heavyHitAt <= pending.observedAtMs()
                && pending.observedAtMs() - heavyHitAt <= HEAVY_HIT_MS;
        if (!recentHeavyHit && (offset < -(combo ? COMBO_MS : BEFORE_MS) || offset > AFTER_MS)) return null;
        var confirmed = pending;
        discardEvidence();
        return confirmed;
    }
}
