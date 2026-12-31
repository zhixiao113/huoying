package dev.huoying.capture;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CooldownReminderTest {
    private static final long END = 30_000;

    @Test void wakesAtNextVisibleTenthIncludingZeroAfterLateTicks() {
        var reminder = new CooldownReminder();
        assertEquals(67, reminder.nextCheckDelayMs(14_967));
        assertEquals(9, reminder.nextCheckDelayMs(109));
        assertEquals(100, reminder.nextCheckDelayMs(100));
        assertEquals(3, reminder.nextCheckDelayMs(3));
        assertEquals(100, reminder.nextCheckDelayMs(0));
    }

    @Test void eachRemainingSecondFiresOncePerCooldown() {
        for (int seconds = 0; seconds <= 15; seconds++) {
            var reminder = new CooldownReminder(seconds);
            long at = END - seconds * 1_000L;
            assertFalse(reminder.due(END, at - 1));
            assertEquals(1, reminder.nextCheckDelayMs(END - at + 1));
            assertTrue(reminder.due(END, at));
            assertFalse(reminder.due(END, at + 10));
            assertFalse(reminder.due(END, END));
            assertTrue(reminder.due(END + 16_000, at + 16_000));
        }
    }

    @Test void zeroCanFireOnFirstTickAfterEndButNotForCancelledOrOldTimers() {
        var reminder = new CooldownReminder(0);
        assertFalse(reminder.due(0, 0));
        assertFalse(reminder.due(0, END));
        assertFalse(reminder.due(END, END - 1));
        assertTrue(reminder.due(END, END + 72));
        assertFalse(reminder.due(END, END + 99));
        assertFalse(new CooldownReminder(0).due(END, END + 1_000));
        assertFalse(new CooldownReminder(2).due(END, END));
    }

    @Test void twoMeansThirteenSecondsAfterDropAndMissingHudSuppressesAlert() {
        var reminder = new CooldownReminder(2);
        long start = END - 15_000;
        assertFalse(reminder.due(END, start + 2_000));
        assertFalse(reminder.due(0, start + 13_000));
        assertTrue(reminder.due(END, start + 13_050));
        assertFalse(reminder.due(END, start + 14_000));
    }

    @Test void invalidValuesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new CooldownReminder(-1));
        assertThrows(IllegalArgumentException.class, () -> new CooldownReminder(16));
    }
}
