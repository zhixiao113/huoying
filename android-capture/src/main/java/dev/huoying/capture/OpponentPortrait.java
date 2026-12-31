package dev.huoying.capture;

import java.nio.ByteBuffer;

/** The active cross ends a fighter's timer. Persistent bench crosses locate the next fighter. */
final class OpponentPortrait {
    private final int width;
    private final int height;
    private final int center;
    private final int innerBench;
    private final int outerBench;
    private long lastScan = -1;
    private int lastMarks;

    OpponentPortrait(int width, int height, boolean left) {
        this.width = width;
        this.height = height;
        center = left ? 254 : 2416;
        innerBench = left ? 950 : 1735;
        outerBench = left ? 820 : 1865;
    }

    // Only positive evidence can advance the lineup. Missing marks may just be occluded.
    int benchDefeats(ByteBuffer plane, int rowStride, int pixelStride, long now, boolean live) {
        if (!live || width <= height || height < 240) {
            lastScan = -1;
            return 0;
        }
        if (lastScan >= 0 && now - lastScan < 80) return 0;
        int marks = (benchCross(plane, rowStride, pixelStride, innerBench) ? 1 : 0)
                | (benchCross(plane, rowStride, pixelStride, outerBench) ? 2 : 0);
        boolean repeated = lastScan >= 0 && now - lastScan <= 350 && marks == lastMarks;
        lastScan = now;
        lastMarks = marks;
        return repeated ? Integer.bitCount(marks) : 0;
    }

    private boolean benchCross(ByteBuffer plane, int row, int pixel, int centerX) {
        for (int y = 144; y <= 152; y += 4) {
            for (int x = centerX - 16; x <= centerX + 16; x += 4) {
                int ink = color(plane, row, pixel, x, y);
                if (ink == 0 || color(plane, row, pixel, x, y - 23) == ink
                        || color(plane, row, pixel, x - 35, y + 6) == ink
                        || color(plane, row, pixel, x + 35, y + 6) == ink) continue;
                if (color(plane, row, pixel, x - 26, y - 21) == ink
                        && color(plane, row, pixel, x + 26, y - 21) == ink
                        && color(plane, row, pixel, x - 13, y + 14) == ink
                        && color(plane, row, pixel, x + 13, y + 14) == ink) return true;
            }
        }
        return false;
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
