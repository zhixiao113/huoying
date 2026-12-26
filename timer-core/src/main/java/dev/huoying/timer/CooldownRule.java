package dev.huoying.timer;

/** Per-game settings for a single ability. All time values use milliseconds. */
public record CooldownRule(String gameId, String abilityId, long durationMs,
                           double minConfidence, long maxEventAgeMs) {
    public CooldownRule {
        if (gameId == null || gameId.isBlank() || abilityId == null || abilityId.isBlank()) {
            throw new IllegalArgumentException("Game and ability IDs are required");
        }
        if (durationMs <= 0 || maxEventAgeMs < 0 || maxEventAgeMs >= durationMs) {
            throw new IllegalArgumentException("Require 0 <= maxEventAgeMs < durationMs");
        }
        if (!Double.isFinite(minConfidence) || minConfidence < 0 || minConfidence > 1) {
            throw new IllegalArgumentException("minConfidence must be in [0, 1]");
        }
    }
}
