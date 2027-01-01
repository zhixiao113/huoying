package dev.huoying.capture;

import dev.huoying.recognition.ChakraObservation;

import java.nio.ByteBuffer;
import java.util.Objects;

/**
 * Candidate-only reader for the opponent's four HUD diamonds.
 *
 * <p>The experimental phone session stabilizes these readings before checking
 * for a one-slot decrease. Other consumers keep their own confidence rules.</p>
 */
public final class CandidateChakraAnalyzer {
    /** Fixed candidate confidence. {@code ChakraRule.initial()} requires 0.85. */
    public static final double CANDIDATE_CONFIDENCE = 0.45;

    private final Roi roi;
    private final ColorRules colors;

    public CandidateChakraAnalyzer() {
        this(Roi.initial(), ColorRules.initial());
    }

    public CandidateChakraAnalyzer(Roi roi, ColorRules colors) {
        this.roi = Objects.requireNonNull(roi, "roi");
        this.colors = Objects.requireNonNull(colors, "colors");
    }

    Roi roi() {
        return roi;
    }

    /**
     * Reads one compact RGBA frame. Invalid layouts, colors, and non-contiguous
     * slot patterns return {@code null} so callers can abstain from updating a
     * baseline.
     */
    public ChakraObservation analyze(CapturedFrame frame, long round) {
        Objects.requireNonNull(frame, "frame");
        if (round < 1) throw new IllegalArgumentException("round must be positive");
        if (frame.pixelFormat() != PixelFormat.RGBA_8888) return null;

        int width = frame.width();
        int height = frame.height();
        long expectedBytes = (long) width * height * 4;
        byte[] data = frame.data();
        if (expectedBytes > Integer.MAX_VALUE || data.length != (int) expectedBytes) return null;

        return read(ByteBuffer.wrap(data), width, height, width * 4, 4, frame.capturedAtMs(), round);
    }

    /** Read only the diamond patches while the caller still owns the ImageReader plane. */
    ChakraObservation read(ByteBuffer source, int width, int height, int rowStride, int pixelStride,
                           long capturedAtMs, long round) {
        return read(source, width, height, rowStride, pixelStride, capturedAtMs, round, false);
    }

    ChakraObservation read(ByteBuffer source, int width, int height, int rowStride, int pixelStride,
                           long capturedAtMs, long round, boolean mirrored) {
        if (width < 1 || height < 1) throw new IllegalArgumentException("invalid plane dimensions");
        RgbaFrameCopier.validateLayout(source, width, height, rowStride, pixelStride);
        var plane = new Plane(source, width, height, rowStride, pixelStride, mirrored);
        Rgb[] slotColors = new Rgb[4];
        int litCount = 0;
        boolean sawLit = false;
        for (int i = 0; i < slotColors.length; i++) {
            double centerX = roi.firstCenterX() + i * roi.horizontalSpacing();
            Rgb color = sample(plane, centerX);
            if (color == null) return null;
            slotColors[i] = color;
            Slot slot = colors.classify(color);
            if (slot == Slot.UNKNOWN) return null;
            if (slot == Slot.LIT) {
                sawLit = true;
                litCount++;
            } else if (sawLit) {
                // A dark slot after a lit slot is ambiguous and is rejected as
                // a candidate, regardless of which direction the HUD fills.
                return null;
            } else if (i > 0 && color.distance(slotColors[0]) > 45) {
                // Reject rows straddling the HUD and the opponent portrait.
                return null;
            }
        }

        if (!hasSlotContrast(plane, slotColors, litCount)) return null;
        // The left HUD can move outward by one pitch. A dark background patch
        // then looks like an empty leading slot. Let the locator find all four.
        if (mirrored && litCount == 3 && hasExtraLitSlot(plane, slotColors[3])) return null;
        return new ChakraObservation(round, capturedAtMs,
                litCount / (double) slotColors.length, CANDIDATE_CONFIDENCE);
    }

    // On an already tracked row, lit cores can saturate together. Require
    // two distinct dark blue diamonds with a cyan seam before trusting white cores.
    ChakraObservation readFlare(ByteBuffer source, int width, int height, int rowStride, int pixelStride,
                                long now, boolean mirrored) {
        var plane = new Plane(source, width, height, rowStride, pixelStride, mirrored);
        double x = roi.firstCenterX(), dx = roi.horizontalSpacing();
        double y = roi.centerY() + 7.0/1200;
        // During a duel flash the lower rim is washed out before the dark centers.
        boolean duel = BattleViewport.standardAspect(width, height);
        double core = duel ? roi.centerY() : y;
        Rgb first = sample(plane, x, core), next = sample(plane, x+dx, core), seam = sample(plane, x+dx/2, core);
        if (first == null || next == null || seam == null || first.distance(next) > (duel ? 55 : 40)
                || colors.classify(first) != Slot.EMPTY || colors.classify(next) != Slot.EMPTY
                || first.blue()-first.green() < 20 || next.blue()-next.green() < 20
                || seam.green() < Math.max(first.green(), next.green()) + 35) return null;
        for (int i = 2; i < 4; i++) {
            Rgb lit = sample(plane, x+i*dx, y);
            if (lit == null || lit.red() < 210 || lit.green() < 235 || lit.blue() < 235) return null;
        }
        return new ChakraObservation(1, now, 0.5, CANDIDATE_CONFIDENCE);
    }

    // The first three dark blue diamonds and their two brighter seams can still
    // identify the row when an elimination effect covers the outer diamond.
    boolean hasEmptyPrefix(ByteBuffer source, int width, int height, int rowStride, int pixelStride,
                           boolean mirrored) {
        var plane = new Plane(source, width, height, rowStride, pixelStride, mirrored);
        Rgb previous = null;
        for (int i = 0; i < 3; i++) {
            double center = roi.firstCenterX() + i * roi.horizontalSpacing();
            Rgb color = sample(plane, center);
            if (color == null || colors.classify(color) != Slot.EMPTY
                    || color.blue() - color.red() < colors.emptyBlueRedGap()
                    || color.blue() - color.green() < 15) return false;
            if (previous != null) {
                Rgb gap = sample(plane, center - 0.5 * roi.horizontalSpacing());
                if (gap == null || gap.blue() >= colors.emptyBlueMaximumExclusive()
                        || previous.distance(color) > 30
                        || gap.green() - Math.max(previous.green(), color.green()) < 25) return false;
            }
            previous = color;
        }
        return true;
    }

    // A warm health-bar gradient can pass the general contrast test. A full
    // row has bright cores, even when the glow between them changes color.
    boolean hasBrightCores(ByteBuffer source, int width, int height, int rowStride, int pixelStride,
                           boolean mirrored) {
        var plane = new Plane(source, width, height, rowStride, pixelStride, mirrored);
        int bright = 0;
        for (int i = 0; i < 4; i++) {
            Rgb color = sample(plane, roi.firstCenterX() + i * roi.horizontalSpacing());
            if (color != null && Math.max(color.red(), Math.max(color.green(), color.blue())) >= 230) bright++;
        }
        return bright >= 3;
    }

    // A single scan line across the login logo can match four bright slots.
    // Require a common palette and three real gaps across the full patches.
    boolean uniformFullRow(ByteBuffer source, int width, int height, int rowStride, int pixelStride,
                           boolean mirrored) {
        var plane = new Plane(source, width, height, rowStride, pixelStride, mirrored);
        int clearBelow = 0;
        Rgb[] centers = new Rgb[4];
        for (int i = 0; i < 4; i++) {
            double x = roi.firstCenterX() + i * roi.horizontalSpacing();
            centers[i] = sample(plane, x);
            if (centers[i] == null) return false;
            Rgb below = sample(plane, x, roi.centerY() + 0.8 * roi.horizontalSpacing() * width / height);
            if (below != null && colors.classify(below) != Slot.LIT) clearBelow++;
            for (int j = 0; j < i; j++) {
                if (centers[i].distance(centers[j]) > 50) return false;
            }
            if (i == 0) continue;
            Rgb gap = sample(plane, x - roi.horizontalSpacing() / 2);
            if (gap == null || Math.min(gap.distance(centers[i]), gap.distance(centers[i - 1])) < 30) return false;
        }
        return clearBelow >= 3;
    }

    private boolean hasExtraLitSlot(Plane plane, Rgb last) {
        Rgb extra = sample(plane, roi.firstCenterX() + 4 * roi.horizontalSpacing());
        if (extra == null || colors.classify(extra) != Slot.LIT || last.distance(extra) > 45) return false;
        Rgb gap = sample(plane, roi.firstCenterX() + 3.5 * roi.horizontalSpacing());
        return gap != null && gap.distance(last) >= colors.minimumSlotGapGreenContrast()
                && gap.distance(extra) >= colors.minimumSlotGapGreenContrast();
    }

    private boolean hasSlotContrast(Plane plane, Rgb[] slotColors, int litCount) {
        int distinctGaps = 0;
        int distinctCenters = 0;
        boolean continuousGold = true;
        for (int i = 0; i < 3; i++) {
            double centerX = roi.firstCenterX() + (i + 0.5) * roi.horizontalSpacing();
            Rgb gap = sample(plane, centerX);
            if (gap == null) return false;
            // The gold energy strip can alternate between yellow and orange, but
            // unlike full diamonds it has no darker seams between bright cores.
            // A first-slot refill can light up both edges of a single diamond.
            // Two filled slots need a darker seam between their separate cores.
            if (litCount == 2 && i == 2
                    && gap.intensity() >= Math.min(slotColors[2].intensity(), slotColors[3].intensity())) {
                return false;
            }
            if (gap.red() < 220 || gap.green() < 155 || gap.blue() > 160) continuousGold = false;
            int threshold = colors.minimumSlotGapGreenContrast();
            boolean left = gap.distance(slotColors[i]) >= threshold;
            boolean right = gap.distance(slotColors[i + 1]) >= threshold;
            if (left || right) distinctGaps++;
            if (left) distinctCenters |= 1 << i;
            if (right) distinctCenters |= 1 << (i + 1);
        }
        // A single bright spot in a continuous bar can contrast with both gaps.
        return !continuousGold && distinctGaps >= 2 && Integer.bitCount(distinctCenters) >= 2;
    }

    private record Plane(ByteBuffer pixels, int width, int height, int rowStride, int pixelStride, boolean mirrored) {}

    private Rgb sample(Plane plane, double centerX) {
        return sample(plane, centerX, roi.centerY());
    }

    private Rgb sample(Plane plane, double centerX, double centerY) {
        int width = plane.width();
        int height = plane.height();
        int centerPixelX = (int) Math.round(centerX * width);
        if (plane.mirrored()) centerPixelX = width - centerPixelX;
        int centerPixelY = (int) Math.round(centerY * height);
        int halfWidth = Math.max(1, (int) Math.round(roi.patchWidth() * width / 2.0));
        int halfHeight = Math.max(1, (int) Math.round(roi.patchHeight() * height / 2.0));
        int left = centerPixelX - halfWidth;
        int top = centerPixelY - halfHeight;
        int right = centerPixelX + halfWidth;
        int bottom = centerPixelY + halfHeight;
        if (left < 0 || top < 0 || right > width || bottom > height) return null;

        long red = 0;
        long green = 0;
        long blue = 0;
        long count = 0;
        int base = plane.pixels().position();
        for (int y = top; y < bottom; y++) {
            int row = base + y * plane.rowStride();
            for (int x = left; x < right; x++) {
                int offset = row + x * plane.pixelStride();
                red += plane.pixels().get(offset) & 0xff;
                green += plane.pixels().get(offset + 1) & 0xff;
                blue += plane.pixels().get(offset + 2) & 0xff;
                count++;
            }
        }
        return count == 0 ? null : new Rgb((int) (red / count), (int) (green / count), (int) (blue / count));
    }

    enum Slot { EMPTY, LIT, UNKNOWN }

    private record Rgb(int red, int green, int blue) {
        int intensity() { return red + green + blue; }

        int distance(Rgb other) {
            return Math.max(Math.abs(red - other.red),
                    Math.max(Math.abs(green - other.green), Math.abs(blue - other.blue)));
        }
    }

    /** Relative screen coordinates and patch size for four slots in configured order. */
    public record Roi(
            double firstCenterX,
            double centerY,
            double horizontalSpacing,
            double patchWidth,
            double patchHeight) {
        public Roi {
            if (!Double.isFinite(firstCenterX) || !Double.isFinite(centerY)
                    || !Double.isFinite(horizontalSpacing) || !Double.isFinite(patchWidth)
                    || !Double.isFinite(patchHeight)) {
                throw new IllegalArgumentException("ROI values must be finite");
            }
            if (firstCenterX < 0 || centerY < 0 || horizontalSpacing <= 0
                    || patchWidth <= 0 || patchHeight <= 0
                    || firstCenterX + 3 * horizontalSpacing > 1
                    || centerY > 1) {
                throw new IllegalArgumentException("ROI values are outside the relative screen");
            }
        }

        public static Roi initial() {
            // Xiaomi 15, 2670 x 1200. Diamond centers x = 2173, 2207, 2241, 2275.
            return new Roi(2173.0 / 2670, 136.0 / 1200, 34.0 / 2670, 0.0038, 0.010);
        }

    }

    /** Calibrated blue/gold rules plus a hue-independent fallback for the default profile. */
    public record ColorRules(
            int litBlueMinimum,
            int litGreenMinimum,
            int litBlueRedGap,
            int emptyBlueMinimumExclusive,
            int emptyBlueMaximumExclusive,
            int emptyGreenMaximumExclusive,
            int emptyBlueRedGap,
            int minimumSlotGapGreenContrast,
            int litGoldRedMinimum,
            int litGoldGreenMinimum,
            int litGoldBlueMaximum) {
        public ColorRules(
                int litBlueMinimum,
                int litGreenMinimum,
                int litBlueRedGap,
                int emptyBlueMinimumExclusive,
                int emptyBlueMaximumExclusive,
                int emptyGreenMaximumExclusive,
                int emptyBlueRedGap,
                int minimumSlotGapGreenContrast) {
            this(litBlueMinimum, litGreenMinimum, litBlueRedGap,
                    emptyBlueMinimumExclusive, emptyBlueMaximumExclusive,
                    emptyGreenMaximumExclusive, emptyBlueRedGap,
                    minimumSlotGapGreenContrast, 170, 110, 160);
        }

        public ColorRules {
            validateChannel(litBlueMinimum, "litBlueMinimum");
            validateChannel(litGreenMinimum, "litGreenMinimum");
            validateChannel(emptyBlueMinimumExclusive, "emptyBlueMinimumExclusive");
            validateChannel(emptyBlueMaximumExclusive, "emptyBlueMaximumExclusive");
            validateChannel(emptyGreenMaximumExclusive, "emptyGreenMaximumExclusive");
            validateChannel(litGoldRedMinimum, "litGoldRedMinimum");
            validateChannel(litGoldGreenMinimum, "litGoldGreenMinimum");
            validateChannel(litGoldBlueMaximum, "litGoldBlueMaximum");
            if (emptyBlueMinimumExclusive >= emptyBlueMaximumExclusive) {
                throw new IllegalArgumentException("empty blue bounds are inverted");
            }
            if (litBlueRedGap < 0 || emptyBlueRedGap < 0 || minimumSlotGapGreenContrast < 0) {
                throw new IllegalArgumentException("color gaps must be non-negative");
            }
        }

        private static final ColorRules DEFAULT = new ColorRules(190, 155, 35, 55, 150,
                100, 30, 30, 170, 110, 160);

        public static ColorRules initial() {
            return DEFAULT;
        }

        private Slot classify(Rgb color) {
            return classify(color.red(), color.green(), color.blue());
        }

        Slot classify(int red, int green, int blue) {
            int blueRedGap = blue - red;
            if (blue > litBlueMinimum && green > litGreenMinimum
                    && blueRedGap > litBlueRedGap) {
                return Slot.LIT;
            }
            if (red >= litGoldRedMinimum && green >= litGoldGreenMinimum && blue <= litGoldBlueMaximum) {
                return Slot.LIT;
            }
            if (blue > emptyBlueMinimumExclusive
                    && blue < emptyBlueMaximumExclusive
                    && green < emptyGreenMaximumExclusive
                    && blueRedGap > emptyBlueRedGap) {
                return Slot.EMPTY;
            }
            if (this == DEFAULT || equals(DEFAULT)) {
                // The brightest channel may be red, green or blue. Reject white
                // flashes, black bars and neutral gray rather than inferring a count.
                int peak = Math.max(red, Math.max(green, blue));
                int spread = peak - Math.min(red, Math.min(green, blue));
                if (peak >= 180 && spread >= 42) return Slot.LIT;
                if (peak >= 50 && peak <= 125 && spread >= 22) return Slot.EMPTY;
            }
            return Slot.UNKNOWN;
        }

        private static void validateChannel(int value, String name) {
            if (value < 0 || value > 255) throw new IllegalArgumentException(name + " must be in [0, 255]");
        }
    }
}
