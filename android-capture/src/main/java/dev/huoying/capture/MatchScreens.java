package dev.huoying.capture;

import java.nio.ByteBuffer;

/** Match boundaries are independent of a fighter's death and the 60-second round clock. */
public final class MatchScreens {
    public enum Signal { NONE, RESULT_PENDING, MATCH_OVER, RESUME }

    private final BattleClock restart = new BattleClock();
    private long lastResult = -1;
    private long lastBars = -1;
    private AdaptiveChakraReader resumeHud;
    private OpponentPortrait resumePortrait;
    private CandidateCaptureSession.PlayerSide resumeSide;
    private int resumeWidth, resumeHeight;
    private long lastHud = -1;

    public void reset() {
        restart.reset();
        lastResult = lastBars = -1;
        resetHud();
    }

    private void resetHud() {
        resumeHud = null;
        resumePortrait = null;
        lastHud = -1;
    }

    public Signal observe(ByteBuffer plane, int w, int h, int row, int pixel, long now,
                          boolean paused, boolean timedOut) {
        return observe(plane,w,h,row,pixel,now,paused,timedOut,null);
    }

    public Signal observe(ByteBuffer plane, int w, int h, int row, int pixel, long now,
                          boolean paused, boolean timedOut, CandidateCaptureSession.PlayerSide playerSide) {
        BattleViewport view = BattleViewport.locate(plane, w, h, row, pixel);
        if (view != null && resultPanel(view)) {
            boolean confirmed = repeated(lastResult, now);
            lastResult = now;
            lastBars = -1;
            resetHud();
            restart.reset();
            return confirmed ? Signal.MATCH_OVER : Signal.RESULT_PENDING;
        }
        lastResult = -1;
        if (!paused || timedOut || view == null || playerSide == null) resetHud();
        if (!paused) return Signal.NONE;
        if (restart.positive(plane, w, h, row, pixel, now)) return Signal.RESUME;
        // A frozen zero often still has both health bars. Only use bars after an occlusion.
        if (!timedOut && view != null) {
            ByteBuffer visible = plane.duplicate();
            visible.position(plane.position() + view.top() * row + view.left() * pixel);
            // After an occlusion the clock or both bars can still be unreadable.
            // Only wake the selected side. Never forward this probe as a drop baseline.
            if (playerSide != null) {
                if (resumeHud == null || resumeSide != playerSide || resumeWidth != view.width()
                        || resumeHeight != view.height()) {
                    resumeSide = playerSide;
                    resumeWidth = view.width();
                    resumeHeight = view.height();
                    resumeHud = new AdaptiveChakraReader(resumeWidth, resumeHeight,
                            playerSide == CandidateCaptureSession.PlayerSide.RIGHT);
                    resumePortrait = new OpponentPortrait(resumeWidth, resumeHeight,
                            playerSide == CandidateCaptureSession.PlayerSide.RIGHT);
                    lastHud = -1;
                }
                if (resumePortrait.crossed(visible, row, pixel)) {
                    lastHud = lastBars = -1;
                    return Signal.NONE;
                }
                if (resumeHud.read(visible, row, pixel, now) != null) {
                    if (repeated(lastHud, now)) return Signal.RESUME;
                    lastHud = now;
                } else lastHud = -1;
            }
            if (VersusNameMatcher.healthBars(visible, view.width(), view.height(), row, pixel)) {
                boolean confirmed = repeated(lastBars, now);
                lastBars = now;
                if (confirmed) return Signal.RESUME;
                return Signal.NONE;
            }
        }
        lastBars = -1;
        return Signal.NONE;
    }

    private static boolean repeated(long last, long now) {
        return last >= 0 && now > last && now - last <= 650;
    }

    // Both score strips, white headings and gold totals. The central round banner
    // ("胜负已分" / "时间耗尽") alone also appears between fighters.
    private static boolean resultPanel(BattleViewport v) {
        for (int side = 0; side < 2; side++) {
            int strips = 0;
            for (int y = 584; y <= 704; y += 8) {
                int hits = 0;
                for (int x = 80; x <= 260; x += 10) {
                    int c = sample(v, side, x, y);
                    int r = c >> 16, g = c >> 8 & 255, b = c & 255;
                    if (side == 0 ? g > r + 20 && b > r + 20 && Math.abs(g-b) < 30
                            : r > g + 25 && r > b + 22 && g < 65 && b < 70) hits++;
                }
                if (hits >= 13) strips++;
            }
            if (strips < 6) return false;
            int white = 0, gold = 0;
            for (int y = 600; y < 695; y += 4) {
                for (int x = 65; x < 275; x += 4) {
                    int c = sample(v, side, x, y);
                    int r = c >> 16, g = c >> 8 & 255, b = c & 255;
                    if (y < 650 && r > 175 && g > 175 && b > 175) white++;
                    if (y >= 650 && r > 165 && g > 120 && b < 115 && r > b + 90) gold++;
                }
            }
            if (white < 10 || gold < 5) return false;
        }
        return true;
    }

    private static int sample(BattleViewport v, int side, int x, int y) {
        int col = x * v.width() / 1000;
        return v.rgb(side == 0 ? col : v.width()-1-col, y * v.height() / 1000);
    }
}
