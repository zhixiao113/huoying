package dev.huoying.capture;

import dev.huoying.recognition.NinjaCatalog;
import dev.huoying.recognition.NinjaName;
import dev.huoying.recognition.NinjaRule;
import dev.huoying.recognition.ChakraObservation;
import dev.huoying.recognition.ChakraRule;
import dev.huoying.recognition.FrameObservation;
import dev.huoying.recognition.RecognitionCoordinator;
import dev.huoying.timer.CooldownRule;
import dev.huoying.timer.CooldownTimer;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CandidateCaptureSessionTest {
    private static final int WIDTH = 2670;
    private static final int HEIGHT = 1200;
    private static final int STRIDE = WIDTH * 4 + 24;
    private static final int OFFSET = 11;
    private final ByteBuffer buffer = ByteBuffer.allocate(OFFSET + HEIGHT * STRIDE).position(OFFSET);
    private long now = 9_000_000;
    private final CandidateCaptureSession session = new CandidateCaptureSession(WIDTH, HEIGHT, () -> now);

    private static final NinjaName TEST_NAME = new NinjaName("测试·甲[版本]");

    @Test void unconfirmedFighterMatchesSingleSlotTimingAndReminderCount() {
        double confidence = CandidateChakraAnalyzer.CANDIDATE_CONFIDENCE;
        var timer = new CooldownTimer(new CooldownRule("huoying", "substitution", 15_000,
                confidence, 1_000), () -> now);
        var original = RecognitionCoordinator.singleSlot(timer, new ChakraRule(confidence, 0.25, 250));
        int previous = -1;
        long deadline = 0;
        for (int slots : new int[]{3, 3, 2, 2, 1, 1}) {
            var stats = feed(session, slots, null);
            var reference = original.acceptCapture(new FrameObservation(1, now, "", 0, 0),
                    slots == previous ? new ChakraObservation(1, now, slots / 4.0, confidence) : null,
                    null, dev.huoying.recognition.BattleEvidence.UNKNOWN, slots == previous ? now - 33 : now);
            previous = slots;
            if (reference.substitutionDecision() == CooldownTimer.Decision.STARTED) deadline = now - 33 + 15_000;
            assertEquals(reference, stats.outcome());
            assertEquals(deadline, stats.reminderDeadline());
        }
        var before = new CooldownReminder();
        var after = new CooldownReminder();
        int reminders = 0;
        for (long tick = now; tick <= deadline; tick += 50) {
            boolean due = after.due(deadline, tick);
            assertEquals(before.due(timer.deadlineMs(), tick), due);
            if (due) reminders++;
        }
        assertEquals(1, reminders);
    }

    @Test void absentDisabledUnknownAndBrokenDefinitionsUseTheBaseRule() {
        var disabled = new NinjaCatalog.Entry("off", "停用", "", List.of(), "skip", Map.of(), false, "", "");
        var valid = NinjaCatalog.load(List.of(disabled), Map.of("skip", params -> () -> sample -> null));
        verifyFallback(valid, null, NinjaCatalog.Status.UNCONFIRMED);
        verifyFallback(valid, TEST_NAME, NinjaCatalog.Status.UNKNOWN);
        verifyFallback(valid, new NinjaName("停用"), NinjaCatalog.Status.DISABLED);
        verifyFallback(NinjaCatalog.load(List.of(disabled), Map.of()), TEST_NAME, NinjaCatalog.Status.INVALID);
    }

    private void verifyFallback(NinjaCatalog catalog, NinjaName name, NinjaCatalog.Status expected) {
        var target = new CandidateCaptureSession(WIDTH, HEIGHT, () -> now, CandidateCaptureSession.PlayerSide.LEFT, catalog);
        for (int n : new int[]{3, 3, 2}) feed(target, n, name);
        assertEquals(1, feed(target, 2, null).starts());
        assertEquals(expected, target.ninjaStatus());
    }

    private CandidateCaptureSession customSession() {
        var entry = new NinjaCatalog.Entry("test", TEST_NAME.key(), "test", List.of(), "delayed",
                Map.of("waitMs", "150"), true, "test", "test");
        var catalog = NinjaCatalog.load(List.of(entry), Map.of("delayed", params -> {
            int waitMs = Integer.parseInt(params.get("waitMs"));
            return () -> new NinjaRule() {
                private CooldownTimer.Event pending;

                @Override public void discardEvidence() { pending = null; }

                @Override public CooldownTimer.Event observe(Sample sample) {
                    if (sample.singleDrop() != null) {
                        pending = sample.reading().fillRatio() == 0.25 ? sample.singleDrop() : null;
                    }
                    if (pending == null || sample.capturedAtMs() - pending.observedAtMs() < waitMs) return null;
                    var event = pending;
                    pending = null;
                    return event;
                }
            };
        }));
        return new CandidateCaptureSession(WIDTH, HEIGHT, () -> now, CandidateCaptureSession.PlayerSide.LEFT, catalog);
    }

    private CandidateCaptureSession.Stats feed(CandidateCaptureSession target, int slots, NinjaName name) {
        battleRow(slots, 2221, 34);
        return target.submit(buffer, STRIDE, 4, now += 33, name);
    }

    @Test void specialRuleUpdatesBaselineWithoutStartingAndBackdatesConfirmation() {
        var custom = customSession();
        feed(custom, 3, TEST_NAME);
        feed(custom, 3, null);
        feed(custom, 2, null);
        var ignored = feed(custom, 2, null);
        assertEquals(NinjaCatalog.Status.MATCHED, custom.ninjaStatus());
        assertEquals(2, ignored.confirmedSlots());
        assertEquals(1, ignored.singleDrops());
        assertEquals(0, ignored.starts());
        feed(custom, 1, null);
        long spent = now;
        var pending = feed(custom, 1, null);
        assertEquals(2, pending.singleDrops());
        assertEquals(0, pending.reminderDeadline());
        now = spent + 150;
        var active = custom.submit(buffer, STRIDE, 4, now);
        assertEquals(1, active.starts());
        assertEquals(14_850, active.outcome().snapshot().remainingMs());
        assertEquals(14_850, active.remainingMs(now));
        assertEquals(spent + 15_000, active.reminderDeadline());
        assertTrue(new CooldownReminder().due(active.reminderDeadline(), spent + 14_000));
        assertEquals(0, feed(custom, 1, null).cooldownSkips());
    }

    @Test void gapDiscardsPendingEvidenceAndDefeatReleasesIdentity() {
        var custom = customSession();
        for (int n : new int[]{2, 2, 1, 1}) feed(custom, n, TEST_NAME);
        now += 251;
        feed(custom, 0, null);
        var recovered = feed(custom, 0, null);
        assertEquals(1, recovered.singleDrops());
        assertEquals(0, recovered.starts());
        assertEquals(NinjaCatalog.Status.MATCHED, custom.ninjaStatus());
        for (int n : new int[]{2, 2, 1, 1}) feed(custom, n, null);
        cross(2416, 0x6cd4fbff);
        feed(custom, 1, TEST_NAME);
        assertTrue(feed(custom, 1, TEST_NAME).defeated());
        assertEquals(NinjaCatalog.Status.UNCONFIRMED, custom.ninjaStatus());
        cross(2416, 0);
        for (int n = 0; n < 8; n++) assertEquals(0, feed(custom, 3, null).starts());
        feed(custom, 2, null);
        assertEquals(1, feed(custom, 2, null).starts());
    }

    @Test void emptyCatalogAcceptsExactly250msBetweenStableCountsButNot251() {
        var session = new CandidateCaptureSession(WIDTH, HEIGHT, () -> now,
                CandidateCaptureSession.PlayerSide.LEFT, NinjaCatalog.load(List.of(), Map.of()));
        assertEquals(NinjaCatalog.Status.EMPTY, session.ninjaStatus());
        for (int gap : new int[]{251, 250}) {
            feed(session, 3, null);
            feed(session, 3, null);
            now += gap - 66;
            feed(session, 2, null);
            assertEquals(gap == 250 ? 1 : 0, feed(session, 2, null).starts());
        }
    }

    private CandidateCaptureSession.Stats startCooldown() {
        battleRow(3, 2221, 34);
        submit();
        submit();
        battleRow(2, 2221, 34);
        submit();
        var active = submit();
        assertEquals(1, active.starts());
        return active;
    }

    @Test void staticMenuCancelsButFrozenBattleDoesNot() {
        var active = startCooldown();
        now = active.deadlineMs() - 1_100;
        assertFalse(active.leftBattle(now));
        java.util.Arrays.fill(buffer.array(), (byte) 0);
        var menu = submit();
        assertFalse(menu.leftBattle(now + 1_199));
        assertTrue(menu.leftBattle(now + 1_200));
        assertFalse(new CooldownReminder().due(menu.reminderDeadline(), now + 100));
    }

    @Test void distantMenuDecorationCannotKeepCooldownAlive() {
        startCooldown();
        java.util.Arrays.fill(buffer.array(), (byte) 0);
        diamonds(3, 1890, 92, 34);
        var menu = submit();
        for (int n = 0; n < 40; n++) menu = submit();
        assertTrue(menu.leftBattle(now));
        assertEquals(0, menu.remainingMs(now));
        assertEquals(0, menu.reminderDeadline());
        assertEquals(1, menu.starts());
        assertEquals(2, menu.lastSlots());
    }

    @Test void briefOcclusionAndVisibleHealthBarsPreserveTimer() {
        var active = startCooldown();
        java.util.Arrays.fill(buffer.array(), (byte) 0);
        for (int n = 0; n < 25; n++) assertFalse(submit().leftBattle(now));
        battleRow(2, 2221, 34);
        assertEquals(active.deadlineMs(), submit().reminderDeadline());
        java.util.Arrays.fill(buffer.array(), (byte) 0);
        for (int x = 370; x < 740; x += 37) {
            patch(x, 101, 0xec5f32ff);
            patch(WIDTH - 1 - x, 101, 0xec5f32ff);
        }
        for (int n = 0; n < 45; n++) {
            var current = submit();
            assertFalse(current.leftBattle(now));
            assertEquals(active.deadlineMs(), current.reminderDeadline());
        }
    }

    @Test
    void defeatCancelsCooldownAndDoesNotCompareTwoFighters() {
        battleRow(3, 2221, 34);
        submit();
        submit();
        battleRow(2, 2221, 34);
        submit();
        var before = submit();
        assertEquals(1, before.starts());
        cross(2416, 0x6cd4fbff);
        assertFalse(submit().defeated());
        var defeated = submit();
        assertTrue(defeated.defeated());
        assertEquals(0, defeated.deadlineMs());
        assertFalse(defeated.outcome().snapshot().active());
        assertFalse(new CooldownReminder().due(defeated.deadlineMs(), before.deadlineMs() - 500));
        battleRow(1, 2221, 34);
        for (int i = 0; i < 12; i++) assertEquals(-1, submit().displaySlots(now));
        cross(2416, 0);
        cross(1850, 0xda5e2bff);
        assertTrue(submit().defeated());
        assertTrue(submit().defeated());
        submit();
        var recovered = submit();
        assertFalse(recovered.defeated());
        assertEquals(1, recovered.displaySlots(now));
        assertEquals(1, recovered.singleDrops());
        assertEquals(2, recovered.outcome().snapshot().round());
        battleRow(0, 2221, 34);
        submit();
        var next = submit();
        assertEquals(2, next.starts());
        assertEquals(0, next.displaySlots(now));
    }

    @Test
    void orangeCrossIsSideSpecificAndSingleFrameDoesNotCancel() {
        var right = new CandidateCaptureSession(WIDTH, HEIGHT, () -> now,
                CandidateCaptureSession.PlayerSide.RIGHT);
        battleRow(0, 447, -34);
        battleRow(4, 2221, 34);
        cross(254, 0xda5e2bff);
        submit();
        assertFalse(right.submit(buffer, STRIDE, 4, now).defeated());
        cross(254, 0);
        submit();
        assertFalse(right.submit(buffer, STRIDE, 4, now).defeated());
        cross(254, 0xda5e2bff);
        for (int n = 0; n < 4; n++) {
            var other = submit();
            assertFalse(other.defeated());
            assertEquals(4, other.displaySlots(now));
            assertEquals(n > 0, right.submit(buffer, STRIDE, 4, now).defeated());
        }
    }

    @Test
    void clippedUpperTipsStillIdentifyTheCross() {
        cross(2416, 0x6cd4fbff);
        for (int y = 80; y < 92; y++) {
            for (int x = 2350; x < 2480; x++) buffer.putInt(OFFSET + STRIDE * y + 4 * x, 0);
        }
        assertFalse(submit().defeated());
        assertTrue(submit().defeated());
    }

    @Test
    void largeSolidFlashAndPartialStrokeDoNotLookLikeDefeat() {
        for (int y = 65; y < 170; y++) {
            for (int x = 2350; x < 2480; x++) buffer.putInt(OFFSET + STRIDE * y + 4 * x, 0x6cd4fbff);
        }
        for (int n = 0; n < 4; n++) assertFalse(submit().defeated());
        java.util.Arrays.fill(buffer.array(), (byte) 0);
        patch(2416, 116, 0xda5e2bff);
        patch(2416, 125, 0xda5e2bff);
        for (int n = 0; n < 4; n++) assertFalse(submit().defeated());
    }

    private void cross(int x, int color) {
        for (int y = 80; y <= 148; y++) {
            int dx = (int) Math.round(Math.abs(y - 118) * (y < 118 ? 1.3 : 0.9));
            for (int i = -11; i <= 11; i++) {
                buffer.putInt(OFFSET + STRIDE * y + 4 * (x + dx + i), color);
                buffer.putInt(OFFSET + STRIDE * y + 4 * (x - dx + i), color);
            }
        }
    }

    @Test
    void firstRefillGlowDoesNotCreateTwoSlotsOrDelayTheNextSpend() {
        for (var side : CandidateCaptureSession.PlayerSide.values()) {
            int first = side == CandidateCaptureSession.PlayerSide.LEFT ? 2221 : 447;
            int pitch = first == 2221 ? 34 : -34;
            for (int interval : new int[]{8, 17, 42}) {
                var target = new CandidateCaptureSession(WIDTH, HEIGHT, () -> now, side);
                battleRow(0, first, pitch);
                target.submit(buffer, STRIDE, 4, now += interval);
                assertEquals(0, target.submit(buffer, STRIDE, 4, now += interval).confirmedSlots());

                // Sampled during a refill. The brightest area is between the two
                // apparent cores, even when the same animation frame repeats.
                patch(first + 2 * pitch, 138, 0x3e8fccff);
                patch(first + 5 * pitch / 2, 138, 0xb3f4feff);
                patch(first + 3 * pitch, 138, 0xb2d7e6ff);
                for (int i = 0; i < 5; i++) {
                    var glow = target.submit(buffer, STRIDE, 4, now += interval);
                    assertNotEquals(2, glow.confirmedSlots());
                }
                battleRow(1, first, pitch);
                target.submit(buffer, STRIDE, 4, now += interval);
                var refill = target.submit(buffer, STRIDE, 4, now += interval);
                assertEquals(1, refill.confirmedSlots());
                assertEquals(0, refill.singleDrops());
                assertEquals(0, refill.deadlineMs());

                battleRow(0, first, pitch);
                assertEquals(0, target.submit(buffer, STRIDE, 4, now += interval).starts());
                long spentAt = now;
                var hit = target.submit(buffer, STRIDE, 4, now += interval);
                assertEquals(1, hit.starts());
                assertEquals(spentAt + 15_000, hit.deadlineMs());
            }
        }
    }

    @Test
    void battleRowStartsEmptyAndIgnoresBrightPortraitAboveIt() {
        var leftHud = new CandidateCaptureSession(WIDTH, HEIGHT, () -> now,
                CandidateCaptureSession.PlayerSide.RIGHT);
        diamonds(2, 342, 102, -36);
        for (int lit : new int[]{0, 1, 0}) {
            battleRow(lit, 447, -34);
            battleRow(4, 2221, 34);
            for (int n = 0; n < 6; n++) {
                var right = submit();
                var left = leftHud.submit(buffer, STRIDE, 4, now);
                if (n == 5) {
                    assertEquals(447, left.firstSlotX());
                    assertEquals(lit, left.lastSlots());
                    assertEquals(2221, right.firstSlotX());
                    assertEquals(4, right.lastSlots());
                    assertEquals(0, right.starts());
                }
            }
        }
        var hit = leftHud.submit(buffer, STRIDE, 4, now += 33);
        assertEquals(1, hit.starts());
        assertEquals(0, hit.lastDropTo());
    }

    @Test
    void obscuredOuterDiamondDoesNotRelocateToPortraitEvenAfterTimeout() {
        var leftHud = new CandidateCaptureSession(WIDTH, HEIGHT, () -> now,
                CandidateCaptureSession.PlayerSide.RIGHT);
        diamonds(2, 342, 102, -36);
        battleRow(0, 447, -34);
        patch(345, 138, 0x4e5054ff);
        for (int n = 0; n < 30; n++) {
            assertEquals(0, leftHud.submit(buffer, STRIDE, 4, now += 33).hudFrames());
        }
        battleRow(1, 447, -34);
        for (int n = 0; n < 8; n++) leftHud.submit(buffer, STRIDE, 4, now += 33);
        var recovered = leftHud.submit(buffer, STRIDE, 4, now += 33);
        assertEquals(1, recovered.lastSlots());
        assertEquals(0, recovered.starts());
    }

    @Test
    void overlayOnlyDisplaysRecentlyConfirmedCounts() {
        battleRow(3, 2221, 34);
        assertEquals(-1, submit().displaySlots(now));
        assertEquals(3, submit().displaySlots(now));
        long confirmed = now;
        battleRow(2, 2221, 34);
        var flicker = submit();
        assertEquals(3, flicker.displaySlots(now));
        assertEquals(-1, flicker.displaySlots(confirmed + 500));
        assertEquals(2, submit().displaySlots(now));
    }

    @Test
    void switchingToBattleRowCannotSpendASlotFromPreviousLayout() {
        diamonds(2);
        submit();
        submit();
        battleRow(1, 2221, 34);
        for (int n = 0; n < 10; n++) assertEquals(2, submit().lastSlots());
        submit();
        var result = submit();
        assertEquals(1, result.displaySlots(now));
        assertEquals(0, result.starts());
    }

    @Test
    void eachChoiceTracksOnlyTheOtherHudAndSwitchingDiscardsOldTimer() {
        var rightPlayer = new CandidateCaptureSession(WIDTH, HEIGHT, () -> now,
                CandidateCaptureSession.PlayerSide.RIGHT);
        for (int step = 0; step < 3; step++) {
            diamonds(step == 2 ? 3 : 4);
            diamonds(step == 0 ? 4 : 3, 505, 154, -33, 0xf76422ff, 0x652012ff);
            for (int i = 0; i < 2; i++) {
                var leftTeam = submit();
                var rightTeam = rightPlayer.submit(buffer, STRIDE, 4, now);
                assertEquals(505, rightTeam.firstSlotX());
                if (i == 1) {
                    assertEquals(step >= 1 ? 1 : 0, rightTeam.starts());
                    assertEquals(step == 2 ? 1 : 0, leftTeam.starts());
                }
            }
        }
        var switched = new CandidateCaptureSession(WIDTH, HEIGHT, () -> now,
                CandidateCaptureSession.PlayerSide.RIGHT);
        var fresh = switched.submit(buffer, STRIDE, 4, now);
        assertEquals(0, fresh.deadlineMs());
        assertEquals(0, fresh.starts());
    }

    @Test
    void retainedChakraOnDefeatedPortraitMustNotResumeTheBattle() {
        java.util.Arrays.fill(buffer.array(), (byte) 0x75);
        var screens = new MatchScreens();
        battleRow(3, 447, -34);
        cross(254, 0xda5e2bff);
        for (int n = 0; n < 4; n++) {
            assertEquals(MatchScreens.Signal.NONE, screens.observe(buffer, WIDTH, HEIGHT, STRIDE, 4,
                    now += 200, true, false, CandidateCaptureSession.PlayerSide.RIGHT));
        }
    }

    @Test
    void phoneReplayKeepsLeftDiamondsAlignedWhenOnlyOneRemains() {
        var target = new CandidateCaptureSession(WIDTH, HEIGHT, () -> now,
                CandidateCaptureSession.PlayerSide.RIGHT);
        // The replay HUD sits above and outside the interactive combat HUD.
        for (int i = 0; i < 8; i++) {
            diamonds(i < 6 ? 2 : 1, 420, 103, -34, 0x9feef2ff, 0x12385eff);
            for (int x : new int[]{403,369,335}) patch(x,103,0x175a71ff);
            var sample = target.submit(buffer, STRIDE, 4, now += 42);
            if (i >= 4) assertEquals(i == 7 ? 1 : 2, sample.confirmedSlots());
            assertEquals(i == 7 ? 1 : 0, sample.starts());
        }
    }

    @Test
    void shiftedLeftHudFillsInReverseAndIgnoresRightHandDrops() {
        var rightTeam = new CandidateCaptureSession(WIDTH, HEIGHT, () -> now,
                CandidateCaptureSession.PlayerSide.RIGHT);
        diamonds(4);
        for (int lit = 4; lit >= 0; lit--) {
            diamonds(lit, 615, 120, -33);
            for (int i = 0; i < 5; i++) {
                now += 33;
                var stats = rightTeam.submit(buffer, STRIDE, 4, now);
                if (i == 4) {
                    assertEquals(615, stats.firstSlotX(), 5);
                    assertEquals(4 - lit, stats.singleDrops());
                    assertEquals(lit, stats.lastSlots());
                }
            }
        }
    }

    @Test
    void leftHudOnePitchOutwardDoesNotCountDarkBackgroundAsFirstSlot() {
        var rightPlayer = new CandidateCaptureSession(WIDTH, HEIGHT, () -> now,
                CandidateCaptureSession.PlayerSide.RIGHT);
        // A dark patch under the preset's first center resembles an empty slot.
        diamonds(0, 505, 154, -33);
        diamonds(4, 472, 154, -33, 0xf7cd47ff);
        for (int frame = 0; frame < 6; frame++) {
            now += 33;
            var stats = rightPlayer.submit(buffer, STRIDE, 4, now);
            assertNotEquals(3, stats.lastSlots());
            if (frame == 5) assertEquals(4, stats.lastSlots());
        }
        diamonds(3, 472, 154, -33, 0xf7cd47ff);
        rightPlayer.submit(buffer, STRIDE, 4, now += 33);
        var hit = rightPlayer.submit(buffer, STRIDE, 4, now += 33);
        assertEquals(3, hit.lastDropTo());
        assertEquals(1, hit.starts());
    }

    @Test
    void reminderFiresOnceAtElapsedFourteenSecondsWithoutNeedingAnotherFrame() {
        diamonds(2);
        submit();
        submit();
        diamonds(1);
        submit();
        long firstDrop = now;
        var start = submit();
        long deadline = start.deadlineMs();
        assertEquals(firstDrop + 15_000, deadline);
        assertEquals(14_967, start.remainingMs(now));
        assertEquals(1_000, start.remainingMs(firstDrop + 14_000));
        var reminder = new CooldownReminder();
        assertFalse(reminder.due(0, now));
        assertFalse(reminder.due(deadline, firstDrop + 13_999));
        assertTrue(reminder.due(deadline, firstDrop + 14_000));
        assertFalse(reminder.due(deadline, firstDrop + 14_001));
        assertFalse(new CooldownReminder().due(deadline, now + 15_000));
        assertTrue(reminder.due(deadline + 15_000, now + 29_101));
        assertEquals(0, start.remainingMs(now + 16_000));
    }

    @Test
    void oneStableDropWithoutSmokeStartsAndKeepsHistory() {
        diamonds(3);
        assertEquals(3, submit().lastSlots());
        submit();
        diamonds(2);
        assertEquals(0, submit().starts());
        var hit = submit();
        assertEquals(CooldownTimer.Decision.STARTED, hit.outcome().substitutionDecision());
        assertEquals(14_967, hit.outcome().snapshot().remainingMs());
        assertEquals(1, hit.starts());
        assertEquals(1, hit.singleDrops());
        assertEquals(2, hit.lastDropTo());
        assertEquals(0, hit.timeRejections());

        // Returning to the diagnostics page removes the HUD.
        java.util.Arrays.fill(buffer.array(), (byte) 0);
        now += 16_000;
        var after = submit();
        assertFalse(after.outcome().snapshot().active());
        assertEquals(4, after.hudFrames());
        assertEquals(2, after.lastSlots());
        assertEquals(1, after.starts());
        assertEquals(2, after.lastDropTo());
        assertEquals(OFFSET, buffer.position());
    }

    @Test
    void ignoresSmokeFlickerRefillsAndMultiSlotSpends() {
        diamonds(3);
        submit();
        submit();
        puff(true);
        submit();
        assertEquals(0, submit().starts());
        diamonds(2);
        submit();
        diamonds(3);
        submit();
        assertEquals(0, submit().starts());
        diamonds(4);
        submit();
        submit();
        diamonds(0);
        submit();
        var result = submit();
        assertEquals(0, result.singleDrops());
        assertEquals(0, result.starts());
    }

    @Test
    void allFourTransitionsCountButActiveCooldownIsNeverRestarted() {
        for (int lit = 4; lit >= 0; lit--) {
            diamonds(lit);
            submit();
            var stats = submit();
            assertEquals(4 - lit, stats.singleDrops());
            if (lit < 4) {
                assertEquals(1, stats.starts());
                assertEquals(3 - lit, stats.cooldownSkips());
                assertEquals(14_967 - (3 - lit) * 66, stats.outcome().snapshot().remainingMs());
            }
        }
        now += 16_000;
        diamonds(1);
        submit();
        submit();
        diamonds(0);
        submit();
        assertEquals(2, submit().starts());
    }

    @Test
    void colorChangesDoNotStartTimerAndDifferentHuesCanDepleteWithoutSmoke() {
        int[] palette = {0xf93742ff, 0x39ef64ff, 0xb343f9ff, 0xfed633ff, 0x29d7ffff};
        for (int color : palette) {
            diamonds(4, 2173, 136, 34, color);
            submit();
            var unchanged = submit();
            assertEquals(4, unchanged.lastSlots());
            assertEquals(0, unchanged.starts());
        }
        for (int lit = 3; lit >= 0; lit--) {
            diamonds(lit, 2173, 136, 34, palette[lit]);
            submit();
            var result = submit();
            assertEquals(lit, result.lastDropTo());
            assertEquals(4 - lit, result.singleDrops());
        }
    }

    @Test
    void shiftedRedDiamondsWithDarkRedEmptiesTriggerWithoutGreenContrast() {
        for (int lit : new int[]{3, 2}) {
            diamonds(lit, 2052, 117, 33, 0xf71822ff, 0x641815ff);
            for (int i = 0; i < 4; i++) submit();
        }
        var result = submit();
        assertEquals(2, result.lastDropTo());
        assertEquals(1, result.starts());
    }

    @Test
    void rejectsStaleDropsAndDoesNotCarryCountersIntoNewSession() {
        diamonds(2);
        submit();
        submit();
        diamonds(1);
        submit();
        long captured = now + 33;
        now = captured + 1_500;
        var late = session.submit(buffer, STRIDE, 4, captured);
        assertEquals(1, late.timeRejections());
        assertEquals(0, late.starts());
        assertThrows(IllegalArgumentException.class, () -> session.submit(buffer, STRIDE, 4, captured));
        var fresh = new CandidateCaptureSession(WIDTH, HEIGHT, () -> now);
        assertEquals(0, fresh.submit(buffer, STRIDE, 4, now).timeRejections());
    }

    @Test
    void recoversShiftedHudOnlyAfterConfirmationAndThenDetectsActualDrop() {
        // Simulate a centered replay with side bars, including row padding and a nonzero base.
        diamonds(3, 2052, 117, 33);
        assertEquals(0, submit().hudFrames());
        assertEquals(0, submit().hudFrames());
        var locked = submit();
        assertEquals(3, locked.lastSlots());
        assertEquals(2052, locked.firstSlotX(), 5);
        assertEquals(117, locked.slotY(), 6);
        assertEquals(33, locked.spacing(), 2);
        submit();
        diamonds(2, 2052, 117, 33);
        assertEquals(0, submit().starts());
        var result = submit();
        assertEquals(1, result.singleDrops());
        assertEquals(1, result.starts());
        assertEquals(4, result.longestHudRun());
    }

    @Test
    void samePhoneLayoutCanBeFoundAtAnotherAspectRatio() {
        var reader = new AdaptiveChakraReader(2133, HEIGHT);
        diamonds(2, 1590, 117, 33);
        assertNull(reader.read(buffer, STRIDE, 4, 0));
        assertNull(reader.read(buffer, STRIDE, 4, 33));
        assertEquals(0.5, reader.read(buffer, STRIDE, 4, 66).fillRatio());
    }

    @Test
    void relocationDoesNotCountAsSpendingOneDiamond() {
        diamonds(3);
        submit();
        submit();
        java.util.Arrays.fill(buffer.array(), (byte) 0);
        diamonds(2, 2052, 117, 33);
        puff(true);
        for (int i = 0; i < 10; i++) assertEquals(3, submit().lastSlots());
        for (int i = 0; i < 3; i++) submit();
        var result = submit();
        assertEquals(2, result.lastSlots());
        assertEquals(0, result.singleDrops());
        assertEquals(0, result.starts());
    }

    @Test
    void searchRejectsUniformColorAndOneFrameCandidates() {
        diamonds(2, 2052, 117, 33);
        submit();
        for (int y = 65; y < 210; y++) {
            for (int x = 1810; x < 2580; x++) {
                buffer.putInt(OFFSET + STRIDE * y + x * 4, 0x9bdbeeff);
            }
        }
        for (int i = 0; i < 12; i++) assertEquals(0, submit().hudFrames());
    }

    @Test
    void scaledCopyRespectsNonzeroBaseAndPixelPadding() {
        var bytes = ByteBuffer.wrap(new byte[]{99, 1, 2, 3, 4, 99, 5, 6, 7, 8}).position(1);
        assertArrayEquals(new byte[]{1, 2, 3, 4, 5, 6, 7, 8},
                RgbaFrameCopier.copyScaled(bytes, 2, 1, 10, 5, 2, 1));
        assertEquals(1, bytes.position());
    }

    @Test void fluctuatingFrameRatesAnchorAtFirstDropAndIgnoreFlicker() {
        for (int interval : new int[]{8, 9, 16, 17, 33, 42}) {
            var target = new CandidateCaptureSession(WIDTH, HEIGHT, () -> now);
            diamonds(3);
            target.submit(buffer, STRIDE, 4, now += 8);
            target.submit(buffer, STRIDE, 4, now += 9);
            diamonds(2);
            assertEquals(0, target.submit(buffer, STRIDE, 4, now += 8).starts());
            diamonds(3);
            assertEquals(0, target.submit(buffer, STRIDE, 4, now += 9).starts());
            diamonds(2);
            assertEquals(0, target.submit(buffer, STRIDE, 4, now += 8).starts());
            long first = now;
            long confirmation = first + interval;
            now = confirmation + 23; // queued worker
            var hit = target.submit(buffer, STRIDE, 4, confirmation);
            assertEquals(1, hit.starts());
            assertEquals(first + 15_000, hit.deadlineMs());
            assertEquals(15_000 - interval - 23, hit.remainingMs(now));
            assertEquals(confirmation, hit.lastConfirmedMs());
        }
    }

    @Test void firstDropTimeControlsCooldownBoundaryEvenWhenConfirmationArrivesLater() {
        for (int delta : new int[]{-1, 0, 1}) {
            var target = new CandidateCaptureSession(WIDTH, HEIGHT, () -> now);
            for (int count : new int[]{4, 4, 3, 3}) feed(target, count, null);
            long end = now - 33 + 15_000;
            now = end + delta - 24;
            battleRow(3, 2221, 34);
            target.submit(buffer, STRIDE, 4, now += 8);
            target.submit(buffer, STRIDE, 4, now += 8);
            battleRow(2, 2221, 34);
            target.submit(buffer, STRIDE, 4, now += 8);
            var next = target.submit(buffer, STRIDE, 4, now += 9);
            assertEquals(delta < 0 ? 1 : 2, next.starts());
            assertEquals(delta < 0 ? end : end + delta + 15_000, next.deadlineMs());
        }
    }

    @Test void interruptedPairCannotBorrowOldTimeOrStartFromStaleEvidence() {
        diamonds(3);
        submit();
        submit();
        diamonds(2);
        submit();
        java.util.Arrays.fill(buffer.array(), (byte) 0);
        submit();
        diamonds(2);
        assertEquals(0, submit().starts());
        long first = now;
        assertEquals(first + 15_000, submit().deadlineMs());
        diamonds(1);
        submit();
        now += 251;
        assertEquals(1, submit().singleDrops());
        assertEquals(1, submit().singleDrops());
    }

    private CandidateCaptureSession.Stats submit() {
        now += 33;
        return session.submit(buffer, STRIDE, 4, now);
    }

    private void diamonds(int lit) {
        diamonds(lit, 2173, 136, 34);
    }

    private void diamonds(int lit, int first, int centerY, int spacing) {
        diamonds(lit, first, centerY, spacing, 0x9bdbeeff);
    }

    private void diamonds(int lit, int first, int centerY, int spacing, int litColor) {
        diamonds(lit, first, centerY, spacing, litColor, 0x1e305dff);
    }

    private void diamonds(int lit, int first, int centerY, int spacing, int litColor, int emptyColor) {
        for (int index = 0; index < 4; index++) {
            int center = first + spacing * index;
            int color = index < 4 - lit ? emptyColor : litColor;
            patch(center, centerY, color);
        }
    }

    @Test void duelRowsReadBothSidesAndARefillCannotStartTheTimer() {
        int width = 2133;
        for (var side : CandidateCaptureSession.PlayerSide.values()) {
            java.util.Arrays.fill(buffer.array(), (byte)0x75);
            boolean left = side == CandidateCaptureSession.PlayerSide.RIGHT;
            var target = new CandidateCaptureSession(width, HEIGHT, () -> now, side);
            int first = left ? 336 : width - 336;
            int drops = 0, previous = 2;
            for (int count : new int[]{2, 3, 2, 1, 0}) {
                battleRow(count, first, left ? -34 : 34);
                var firstFrame = target.submit(buffer, STRIDE, 4, now += 33);
                assertEquals(count, firstFrame.lastSlots());
                assertEquals(drops, firstFrame.singleDrops());
                var stable = target.submit(buffer, STRIDE, 4, now += 33);
                if (count < previous) drops++;
                assertEquals(count, stable.confirmedSlots());
                assertEquals(34, stable.spacing());
                assertEquals(drops, stable.singleDrops());
                assertEquals(Math.min(1, drops), stable.starts());
                previous = count;
            }
        }
    }

    private void battleRow(int lit, int first, int spacing) {
        diamonds(lit, first, 138, spacing, lit == 4 ? 0xf5c946ff : 0xb1e6f6ff, 0x1e315bff);
        for (int i = 0; i < 3; i++) {
            patch(first + spacing * i + spacing / 2, 138, lit == 4 ? 0xb75435ff : 0x2e626fff);
        }
    }

    private void patch(int center, int centerY, int color) {
        for (int y = centerY - 6; y < centerY + 6; y++) {
            for (int x = center - 5; x < center + 5; x++) {
                buffer.putInt(OFFSET + STRIDE * y + 4 * x, color);
            }
        }
    }

    private void puff(boolean visible) {
        for (int y = 430; y < 730; y++) {
            for (int x = 1100; x < 1470; x++) {
                buffer.putInt(OFFSET + STRIDE * y + 4 * x, visible ? 0xedededff : 0);
            }
        }
    }
}
