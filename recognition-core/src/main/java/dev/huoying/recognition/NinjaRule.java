package dev.huoying.recognition;

import dev.huoying.timer.CooldownTimer;

/** One instance per fighter. Keep pending evidence and ability clocks here, never in the timer. */
@FunctionalInterface
public interface NinjaRule {
    /** Return the original event on confirmation, or null while waiting or ignoring a spend. */
    CooldownTimer.Event observe(Sample sample);

    /** Opt in only for rules with independent evidence of a hit on this spend. */
    default boolean allowExpiryOverlap() { return false; }

    /** Forget unpaired evidence after an observation gap, without losing the fighter's identity. */
    default void discardEvidence() {}

    /** Reading is absent on unstable/missing frames. A single drop is a candidate, not a timer start. */
    record Sample(long capturedAtMs, ChakraObservation reading, ChakraTracker.Decision decision,
                  CooldownTimer.Event singleDrop, BattleEvidence battle) {}
}
