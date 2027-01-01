package dev.huoying.recognition;

/** Per-frame observations only. Missing or newly acquired bars have no comparable history. */
public record BattleEvidence(int seconds, int filledPixels, Health health, boolean heavyHit) {
    public BattleEvidence(int seconds, int filledPixels, Health health) {
        this(seconds, filledPixels, health, false);
    }
    public enum Health { UNREADABLE, BASELINE, STABLE, DECREASED }
    public static final BattleEvidence UNKNOWN = new BattleEvidence(-1, -1, Health.UNREADABLE);
}
