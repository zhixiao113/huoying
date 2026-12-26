package dev.huoying.game;

import dev.huoying.timer.CooldownRule;

public final class HuoyingGame {
    public static final String GAME_ID = "huoying";
    public static final String GAME_NAME = "火影忍者";
    public static final String ABILITY_ID = "substitution";
    public static final long DEFAULT_COOLDOWN_MS = 15_000L;

    private HuoyingGame() {}

    public static CooldownRule substitution() {
        return substitution(DEFAULT_COOLDOWN_MS);
    }

    public static CooldownRule substitution(long durationMs) {
        // Initial thresholds for replay testing. Calibrate against labeled device footage.
        if (durationMs <= 0) throw new IllegalArgumentException("durationMs must be positive");
        return new CooldownRule(GAME_ID, ABILITY_ID, durationMs, 0.85, Math.min(1_000L, durationMs - 1));
    }
}
