package dev.huoying.game;

import dev.huoying.timer.CooldownTimer;
import org.junit.jupiter.api.Test;

import static dev.huoying.timer.CooldownTimer.Decision.STARTED;
import static dev.huoying.timer.CooldownTimer.Side.OPPONENT;
import static org.junit.jupiter.api.Assertions.*;

class HuoyingGameTest {
    @Test
    void substitutionDefaultsToFifteenSecondsAndAccountsForFrameDelay() {
        var timer = new CooldownTimer(HuoyingGame.substitution(), () -> 1300L);
        assertEquals(STARTED, timer.observe(new CooldownTimer.Event(1, 1000, OPPONENT, 1)));
        assertEquals(14700, timer.snapshot().remainingMs());
    }

    @Test
    void modeOverridesDoNotMutateDefaults() {
        var shorter = HuoyingGame.substitution(800);
        assertEquals(800, shorter.durationMs());
        assertTrue(shorter.maxEventAgeMs() < shorter.durationMs());
        assertEquals(15000, HuoyingGame.substitution().durationMs());
        assertThrows(IllegalArgumentException.class, () -> HuoyingGame.substitution(0));
    }
}
