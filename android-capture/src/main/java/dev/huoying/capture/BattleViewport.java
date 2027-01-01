package dev.huoying.capture;

import java.nio.ByteBuffer;

/** Borrowed until submit returns. Coordinates below are relative to the visible game. */
record BattleViewport(ByteBuffer plane, int row, int pixel, int left, int top, int width, int height) {
    static boolean standardAspect(int width, int height) {
        return Math.abs((double) width / height - 16.0 / 9) < 0.025;
    }

    static BattleViewport locate(ByteBuffer plane, int w, int h, int row, int pixel) {
        if (h < 360 || w < h * 1.5) return null;
        int t = VersusNameMatcher.inset(plane, w, h, pixel, row, false);
        int b = VersusNameMatcher.inset(plane, w, h, pixel, row, true);
        int l = VersusNameMatcher.inset(plane, h, w, row, pixel, false);
        int r = VersusNameMatcher.inset(plane, h, w, row, pixel, true);
        if (t < 0 || b < 0 || l < 0 || r < 0 || h-t-b < 360 || w-l-r < 1.5*(h-t-b)) return null;
        return new BattleViewport(plane, row, pixel, l, t, w-l-r, h-t-b);
    }

    int rgb(int x, int y) {
        int p = plane.position() + (top + y) * row + (left + x) * pixel;
        return (plane.get(p) & 255) << 16 | (plane.get(p+1) & 255) << 8 | (plane.get(p+2) & 255);
    }

    int scale(int units) { return Math.round(units * height / 1200f); }
}
