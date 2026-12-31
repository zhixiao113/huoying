package dev.huoying.recognition;

import dev.huoying.recognition.BattleEvidence.Health;
import dev.huoying.timer.CooldownTimer;

/** Both forms can spend one point on a skill without taking damage. */
final class BorutoMomoshikiRule implements NinjaRule {
    // Relative to the first frame of the spend, not its later two-frame confirmation.
    private static final int BEFORE_MS = 250;
    private static final int AFTER_MS = 120;
    private long damageAt = -1;
    private CooldownTimer.Event pending;
    private double remaining;

    @Override public void discardEvidence() {
        damageAt = -1;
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
        if (pending != null && (now - pending.observedAtMs() > AFTER_MS
                || sample.reading() != null && sample.reading().fillRatio() != remaining)) {
            pending = null;
        }
        if (health == Health.DECREASED) damageAt = now;
        if (sample.singleDrop() != null) {
            pending = sample.singleDrop();
            remaining = sample.reading().fillRatio();
        }
        // An unstable count may be the first frame of the next spend. Keep the hit
        // until we can attribute it to a stable count instead of timing the prior skill.
        if (pending == null || damageAt < 0 || sample.reading() == null) return null;
        long offset = damageAt - pending.observedAtMs();
        if (offset < -BEFORE_MS || offset > AFTER_MS) return null;
        var confirmed = pending;
        discardEvidence();
        return confirmed;
    }
}
