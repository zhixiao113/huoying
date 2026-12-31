package dev.huoying.capture;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.List;

import static dev.huoying.capture.VersusNameMatcher.Result.*;
import static dev.huoying.capture.VersusSelection.Change;
import static org.junit.jupiter.api.Assertions.assertEquals;

class VersusNameMatcherTest {
    private static final int WIDTH = 2670, HEIGHT = 1200, ROW = WIDTH * 4 + 24, OFFSET = 9;
    private final ByteBuffer frame = ByteBuffer.allocate(ROW * HEIGHT + OFFSET).position(OFFSET);
    private final VersusNameMatcher matcher = new VersusNameMatcher(List.of(glyph(false), glyph(true)));

    VersusNameMatcherTest() {
        rect(0, 0, WIDTH, HEIGHT, 0x242424ff);
    }

    private void rect(int x, int y, int w, int h, int color) {
        for (int j = y; j < y + h; j++) {
            for (int i = x; i < x + w; i++) frame.putInt(OFFSET + j * ROW + 4 * i, color);
        }
    }

    private void versus() {
        rect(300, 800, 1000, 150, 0x2369acff);
        rect(1400, 800, 1000, 150, 0xa03520ff);
        rect(1300, 950, 120, 180, 0xfcc835ff);
    }

    @Test void scorePanelNeedsBothTeamsAndTwoCloseSamples() {
        var screens = new MatchScreens();
        versus();
        assertEquals(UNKNOWN, new VersusNameMatcher(List.of()).read(frame, WIDTH, HEIGHT, ROW, 4, false));
        assertEquals(MatchScreens.Signal.NONE, screens.observe(frame, WIDTH, HEIGHT, ROW, 4, 100, false, false));
        for (int side : new int[]{0, 1}) {
            int x = side == 0 ? 150 : WIDTH-750;
            rect(x, 695, 600, 155, side == 0 ? 0x156367ff : 0x710a13ff);
            rect(x+50, 735, 430, 18, 0xffffffff);
            rect(x+80, 797, 150, 12, 0xffca12ff);
            if (side == 0) assertEquals(MatchScreens.Signal.NONE,
                    screens.observe(frame, WIDTH, HEIGHT, ROW, 4, 300, false, false));
        }
        assertEquals(MatchScreens.Signal.RESULT_PENDING, screens.observe(frame, WIDTH, HEIGHT, ROW, 4, 500, false, false));
        assertEquals(MatchScreens.Signal.RESULT_PENDING, screens.observe(frame, WIDTH, HEIGHT, ROW, 4, 1500, true, true));
        assertEquals(MatchScreens.Signal.MATCH_OVER, screens.observe(frame, WIDTH, HEIGHT, ROW, 4, 1700, true, true));
        screens.reset();
        assertEquals(MatchScreens.Signal.RESULT_PENDING, screens.observe(frame, WIDTH, HEIGHT, ROW, 4, 1900, false, false));
    }

    @Test void barsCanResumeAfterOcclusionButNotOnFrozenZero() {
        var screens = new MatchScreens();
        rect(350, 93, 350, 15, 0xeb6033ff);
        rect(1970, 93, 350, 15, 0xeb6033ff);
        for (int i = 0; i < 5; i++) {
            assertEquals(MatchScreens.Signal.NONE, screens.observe(frame, WIDTH, HEIGHT, ROW, 4, i*200, true, true));
        }
        screens.reset();
        assertEquals(MatchScreens.Signal.NONE, screens.observe(frame, WIDTH, HEIGHT, ROW, 4, 1000, true, false));
        assertEquals(MatchScreens.Signal.RESUME, screens.observe(frame, WIDTH, HEIGHT, ROW, 4, 1200, true, false));
    }

    @Test void onlySelectedChakraRowCanResumeAfterOcclusionWithoutBarsOrClock() {
        var screens = new MatchScreens();
        for (int i = 0; i < 4; i++) rect(442-34*i,132,10,12,i == 0 ? 0x1e315bff : 0xb1e6f6ff);
        for (int i = 0; i < 4; i++) {
            assertEquals(MatchScreens.Signal.NONE, screens.observe(frame, WIDTH, HEIGHT, ROW, 4,
                    i*200, true, true, CandidateCaptureSession.PlayerSide.RIGHT));
        }
        for (int i = 4; i < 8; i++) {
            assertEquals(MatchScreens.Signal.NONE, screens.observe(frame, WIDTH, HEIGHT, ROW, 4,
                    i*200, true, false, CandidateCaptureSession.PlayerSide.LEFT));
        }
        assertEquals(MatchScreens.Signal.NONE, screens.observe(frame, WIDTH, HEIGHT, ROW, 4,
                1600, true, false, CandidateCaptureSession.PlayerSide.RIGHT));
        assertEquals(MatchScreens.Signal.RESUME, screens.observe(frame, WIDTH, HEIGHT, ROW, 4,
                1800, true, false, CandidateCaptureSession.PlayerSide.RIGHT));
    }

    private static boolean stroke(int x, int y, boolean flip) {
        if (x < 3 || x >= 37 || y < 3 || y >= 37) return false;
        return flip ? (y < 10 || x >= 17 && x < 23) : (x < 9 || x >= 31 || y >= 17 && y < 23);
    }

    private static VersusNameMatcher.Glyph glyph(boolean flip) {
        boolean[] ink = new boolean[1600];
        for (int i = 0; i < ink.length; i++) ink[i] = stroke(i % 40, i / 40, flip);
        return new VersusNameMatcher.Glyph(40, ink, 40, 40);
    }

    private void name(int x, boolean reverse) {
        name(x, 1092, reverse);
    }

    private void name(int x, int y, boolean reverse) {
        for (int i = 0; i < 80; i++) {
            for (int j = 0; j < 40; j++) {
                if (stroke(i % 40, j, reverse ^ (i >= 40))) rect(x+i, y+j, 1, 1, 0xffffffff);
            }
        }
    }

    @Test void settledCardsAllowLowerNicknameBeforeEmblemAndRejectDuplicate() {
        name(290, 1115, false);
        assertEquals(OUTSIDE, matcher.read(frame, WIDTH, HEIGHT, ROW, 4, false, 100, false));
        assertEquals(LEFT, matcher.read(frame, WIDTH, HEIGHT, ROW, 4, false, 300, true));
        name(WIDTH-380, 1115, false);
        assertEquals(UNKNOWN, matcher.read(frame, WIDTH, HEIGHT, ROW, 4, false, 500, true));
    }

    private void battleName(int x, boolean square) {
        name(x, 46, false);
        for (int y = 52; y < 84; y++) {
            int offset = square ? 0 : Math.abs(y - 67) / 4;
            int thickness = square && (y < 56 || y >= 80) ? 8 : 4;
            rect(x - 10 + offset, y, thickness, 1, 0xffffffff);
            rect(x + 90 - offset - thickness, y, thickness, 1, 0xffffffff);
        }
    }

    @Test void battleRequiresBothBarsAndOnlyMatchesTheNicknameInParentheses() {
        rect(350, 93, 350, 15, 0xeb6033ff);
        battleName(480, true);
        assertEquals(OUTSIDE, read());
        assertEquals(VersusNameMatcher.Scan.OUTSIDE, matcher.lastScan());
        rect(1970, 93, 350, 15, 0xeb6033ff);
        assertEquals(OUTSIDE, read());
        assertEquals(VersusNameMatcher.Scan.HEALTH_BARS, matcher.lastScan());
        battleName(2170, false);
        assertEquals(BATTLE_RIGHT, read());
        assertEquals(VersusNameMatcher.Scan.BRACKETED_NAME, matcher.lastScan());
        assertEquals(OUTSIDE, matcher.read(frame, WIDTH, HEIGHT, ROW, 4, false));
        assertEquals(VersusNameMatcher.Scan.OUTSIDE, matcher.lastScan());
        battleName(650, false);
        rect(730, 71, 12, 15, 0);
        assertEquals(OUTSIDE, read());
        rect(2150, 46, 140, 39, 0);
        assertEquals(BATTLE_LEFT, read());
    }

    @Test void confirmedBattleNameSelectsEitherSideWithoutManualInput() {
        rect(350, 93, 190, 15, 0xeb6033ff);
        rect(1970, 93, 350, 15, 0xeb6033ff);
        for (int x : new int[]{640, 2170}) {
            var choice = new VersusSelection();
            battleName(x, false);
            assertEquals(Change.NONE, choice.observe(read(), 0));
            assertEquals(x == 640 ? Change.LEFT : Change.RIGHT, choice.observe(read(), 200));
            assertEquals(Change.NONE, choice.observe(read(), 400));
            rect(x - 12, 46, 120, 39, 0);
        }
    }

    @Test void oneBarAndACorrectNicknameStillNeedALiveClock() {
        rect(350, 93, 190, 15, 0xeb6033ff);
        battleName(640, false);
        for (long now : new long[]{100, 300, 500}) {
            assertEquals(OUTSIDE, matcher.read(frame, WIDTH, HEIGHT, ROW, 4, true, now));
        }
    }

    @Test void missedOrInconclusiveLoadingCanRecoverWithoutRestartingTheTimer() {
        var choice = new VersusSelection();
        assertEquals(Change.NONE, choice.observe(UNKNOWN, 0));
        assertEquals(Change.WAIT, choice.observe(UNKNOWN, 200));
        assertEquals(Change.NONE, choice.observe(BATTLE_LEFT, 400));
        assertEquals(Change.NONE, choice.observe(BATTLE_RIGHT, 600));
        assertEquals(Change.RIGHT, choice.observe(BATTLE_RIGHT, 800));
        assertEquals(Change.NONE, choice.observe(BATTLE_LEFT, 5000));
        assertEquals(Change.NONE, choice.observe(BATTLE_LEFT, 5200));
        assertEquals(Change.NONE, choice.observe(UNKNOWN, 5400));
        assertEquals(Change.WAIT, choice.observe(UNKNOWN, 5600));
        assertEquals(Change.NONE, choice.observe(BATTLE_LEFT, 5800));
        assertEquals(Change.LEFT, choice.observe(BATTLE_LEFT, 6000));
    }

    @Test void battleNeverOverridesAManualChoiceEvenAfterLongAbsenceOfVs() {
        var choice = new VersusSelection();
        assertEquals(Change.NONE, choice.observe(BATTLE_RIGHT, 0));
        choice.manual();
        assertEquals(Change.NONE, choice.observe(BATTLE_RIGHT, 200));
        choice.observe(OUTSIDE, 3400);
        assertEquals(Change.NONE, choice.observe(BATTLE_RIGHT, 3600));
        assertEquals(Change.NONE, choice.observe(BATTLE_RIGHT, 3800));
    }

    private VersusNameMatcher.Result read() {
        var result = matcher.read(frame, WIDTH, HEIGHT, ROW, 4);
        assertEquals(OFFSET, frame.position());
        return result;
    }

    @Test void bothSidesMustNotSilentlyPickTheFirstMatch() {
        name(2224, false);
        assertEquals(OUTSIDE, read());
        versus();
        assertEquals(RIGHT, read());
        assertEquals(VersusNameMatcher.Scan.VS, matcher.lastScan());
        name(380, false);
        assertEquals(UNKNOWN, read());
    }

    @Test void rejectsReorderedCharactersAndIgnoresTitleAndLevel() {
        versus();
        name(2224, true);
        rect(280, 1030, 180, 45, 0xffffffff);
        rect(310, 1098, 40, 36, 0xf3c644ff);
        assertEquals(UNKNOWN, read());
        name(380, false);
        assertEquals(LEFT, read());
    }

    @Test void differentAspectRatiosAndOffsetContentUseVisibleFrame() {
        versus();
        name(2224, false);
        for (int[] geometry : new int[][]{{1920,1080,0,0}, {2400,1080,0,0}, {1920,864,0,108},
                {2136,960,120,50}, {1280,720,30,0}}) {
            int w = geometry[0], h = geometry[1], x0 = geometry[2], y0 = geometry[3];
            int width = w + x0 * 2, height = h + 2 * y0;
            var scaled = ByteBuffer.allocate(width * height * 4);
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int source = OFFSET + (y * HEIGHT / h) * ROW + (x * WIDTH / w) * 4;
                    scaled.putInt(((y + y0) * width + x0 + x) * 4, frame.getInt(source));
                }
            }
            assertEquals(RIGHT, matcher.read(scaled, width, height, width * 4, 4), w + "x" + h);
        }
    }

    @Test void similarNamesOnBothSidesStayManual() {
        versus();
        name(380, false);
        name(2224, false);
        rect(2229, 1102, 4, 7, 0);
        assertEquals(UNKNOWN, read());
    }

    @Test void manualOverrideSurvivesPendingMatchAndBriefFlicker() {
        var choice = new VersusSelection();
        assertEquals(Change.NONE, choice.observe(RIGHT, 0));
        choice.manual();
        assertEquals(Change.NONE, choice.observe(RIGHT, 200));
        choice.observe(OUTSIDE, 400);
        choice.observe(OUTSIDE, 800);
        choice.observe(RIGHT, 1000);
        assertEquals(Change.NONE, choice.observe(RIGHT, 1200));
    }

    @Test void newVersusPageMustConfirmAgainAndMaySwitchSides() {
        var choice = new VersusSelection();
        assertEquals(Change.NONE, choice.observe(LEFT, 0));
        assertEquals(Change.NONE, choice.observe(LEFT, 2000));
        assertEquals(Change.LEFT, choice.observe(LEFT, 2200));
        assertEquals(Change.NONE, choice.observe(LEFT, 2400));
        choice.observe(OUTSIDE, 2600);
        choice.observe(OUTSIDE, 5800);
        assertEquals(Change.NONE, choice.observe(UNKNOWN, 6000));
        assertEquals(Change.WAIT, choice.observe(UNKNOWN, 6200));
        assertEquals(Change.NONE, choice.observe(RIGHT, 6400));
        assertEquals(Change.RIGHT, choice.observe(RIGHT, 6600));
    }
}
