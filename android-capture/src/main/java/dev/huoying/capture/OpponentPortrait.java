package dev.huoying.capture;

import java.nio.ByteBuffer;

/** Sparse samples of the active portrait only. Bench portraits keep their marks across rounds. */
final class OpponentPortrait {
    private final int width;
    private final int height;
    private final int center;

    OpponentPortrait(int width, int height, boolean left) {
        this.width = width;
        this.height = height;
        center = left ? 254 : 2416;
    }

    // The session validates the RGBA plane before calling this method.
    boolean crossed(ByteBuffer plane, int rowStride, int pixelStride) {
        if (width <= height || height < 240) return false;
        for (int shift = -6; shift <= 6; shift += 3) {
            int x = center + shift;
            int ink = color(plane, rowStride, pixelStride, x, 116);
            if (ink == 0 || color(plane, rowStride, pixelStride, x, 125) != ink) continue;
            // Require both strokes, and clear spaces between and outside them.
            if (color(plane, rowStride, pixelStride, x, 86) == ink
                    || color(plane, rowStride, pixelStride, x - 45, 121) == ink
                    || color(plane, rowStride, pixelStride, x + 45, 121) == ink) continue;
            if (arm(plane, rowStride, pixelStride, x, -1, ink)
                    && arm(plane, rowStride, pixelStride, x, 1, ink)) return true;
        }
        return false;
    }

    private boolean arm(ByteBuffer plane, int rowStride, int pixelStride, int x, int direction, int ink) {
        // Stay inside the stroke: the tips can be clipped or blended during scaling.
        return color(plane, rowStride, pixelStride, x + direction * 35, 93) == ink
                && color(plane, rowStride, pixelStride, x + direction * 23, 100) == ink
                && (color(plane, rowStride, pixelStride, x + direction * 16, 136) == ink
                    || color(plane, rowStride, pixelStride, x + direction * 22, 142) == ink);
    }

    private int color(ByteBuffer plane, int rowStride, int pixelStride, int x, int y) {
        int offset = plane.position() + (int) Math.round(y * height / 1200.0) * rowStride
                + (int) Math.round(x * width / 2670.0) * pixelStride;
        int r = plane.get(offset) & 255;
        int g = plane.get(offset + 1) & 255;
        int b = plane.get(offset + 2) & 255;
        if (b > 145 && b - r > 65 && g - r > 40 && b >= g) return 1;
        if (r >= 125 && r - g > 60 && r - b > 80 && g - b >= 12) return 2;
        return 0;
    }
}
