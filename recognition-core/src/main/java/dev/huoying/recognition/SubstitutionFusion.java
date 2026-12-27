package dev.huoying.recognition;

import dev.huoying.timer.CooldownTimer;

/** Pair one debounced visual onset with one fresh resource decrease in either order. */
final class SubstitutionFusion {
    // HUD consumption usually precedes smoke. A long visual lead risks
    // matching the local player's preceding substitution to the opponent.
    private static final long MAX_VISUAL_LEAD_MS = 100;
    private static final long MAX_DROP_LEAD_MS = 250;
    // A full diamond is 0.25. Accept partial continuous bar estimates, but not
    // small fluctuations or multi-slot spends. These are provisional bounds.
    private static final double MIN_DROP = 0.10;
    private static final double MAX_DROP = 0.30;

    private CooldownTimer.Event visual;
    private Long dropMs;
    private double droppedTo;
    private boolean hasBaseline;

    void reset() {
        visual = null;
        dropMs = null;
        hasBaseline = false;
    }

    CooldownTimer.Event update(long now, CooldownTimer.Event onset, ChakraTracker.Decision decision,
                               ChakraTracker.Snapshot reading) {
        if (visual != null && now - visual.observedAtMs() > MAX_VISUAL_LEAD_MS) visual = null;
        if (dropMs != null && now - dropMs > MAX_DROP_LEAD_MS) dropMs = null;
        if (onset != null) visual = onset;

        switch (decision) {
            case INITIALIZED, STALE -> {
                dropMs = null;
                hasBaseline = true;
            }
            case DECREASED -> {
                double delta = reading.decrease();
                dropMs = hasBaseline && delta >= MIN_DROP && delta <= MAX_DROP ? now : null;
                droppedTo = reading.fillRatio();
                hasBaseline = true;
            }
            case UPDATED -> {
                // A rebound invalidates an unpaired dip, even within the window.
                if (dropMs != null && reading.fillRatio() - droppedTo >= MIN_DROP) dropMs = null;
                hasBaseline = true;
            }
            case RESET, LOW_CONFIDENCE -> {
                // A previously observed drop can still match a later smoke frame.
                // Do not infer a new drop across a missing or unreliable sample.
                hasBaseline = false;
            }
            default -> { return null; }
        }

        if (visual == null || dropMs == null) return null;
        var match = new CooldownTimer.Event(visual.round(), Math.min(dropMs, visual.observedAtMs()),
                visual.side(), visual.confidence());
        visual = null;
        dropMs = null;
        return match;
    }
}
