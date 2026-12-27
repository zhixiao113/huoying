package dev.huoying.capture;

import dev.huoying.recognition.ChakraObservation;

import java.util.Objects;

/**
 * Candidate-only reader for the opponent's four HUD diamonds.
 *
 * <p>This deliberately uses a small, configurable color heuristic. It is
 * useful for inspecting captured RGBA frames and building labels, but its
 * fixed confidence is below the initial production chakra threshold and must
 * not be wired directly to the timer.</p>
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

        Slot[] slots = new Slot[4];
        Rgb[] slotColors = new Rgb[4];
        int litCount = 0;
        boolean sawLit = false;
        for (int i = 0; i < slots.length; i++) {
            double centerX = roi.firstCenterX() + i * roi.horizontalSpacing();
            Rgb color = sample(data, width, height, centerX, roi.centerY(), roi, width, height);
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
            }
            slots[i] = slot;
        }

        if ((litCount == 0 || litCount == slots.length)
                && hasUniformSlotAndGapColor(data, width, height, slotColors)) {
            return null;
        }
        return new ChakraObservation(round, frame.capturedAtMs(),
                litCount / (double) slots.length, CANDIDATE_CONFIDENCE);
    }

    private boolean hasUniformSlotAndGapColor(byte[] data, int width, int height, Rgb[] slotColors) {
        long slotGreen = 0;
        for (Rgb color : slotColors) slotGreen += color.green();
        long gapGreen = 0;
        for (int i = 0; i < 3; i++) {
            double centerX = roi.firstCenterX() + (i + 0.5) * roi.horizontalSpacing();
            Rgb gap = sample(data, width, height, centerX, roi.centerY(), roi, width, height);
            if (gap == null) return true;
            gapGreen += gap.green();
        }
        long averageSlotGreen = slotGreen / slotColors.length;
        long averageGapGreen = gapGreen / 3;
        return Math.abs(averageSlotGreen - averageGapGreen) < colors.minimumSlotGapGreenContrast();
    }

    private static Rgb sample(
            byte[] data,
            int width,
            int height,
            double centerX,
            double centerY,
            Roi roi,
            int frameWidth,
            int frameHeight) {
        int centerPixelX = (int) Math.round(centerX * frameWidth);
        int centerPixelY = (int) Math.round(centerY * frameHeight);
        int halfWidth = Math.max(1, (int) Math.round(roi.patchWidth() * frameWidth / 2.0));
        int halfHeight = Math.max(1, (int) Math.round(roi.patchHeight() * frameHeight / 2.0));
        int left = centerPixelX - halfWidth;
        int top = centerPixelY - halfHeight;
        int right = centerPixelX + halfWidth;
        int bottom = centerPixelY + halfHeight;
        if (left < 0 || top < 0 || right > width || bottom > height) return null;

        long red = 0;
        long green = 0;
        long blue = 0;
        long count = 0;
        for (int y = top; y < bottom; y++) {
            int row = y * width * 4;
            for (int x = left; x < right; x++) {
                int offset = row + x * 4;
                red += data[offset] & 0xff;
                green += data[offset + 1] & 0xff;
                blue += data[offset + 2] & 0xff;
                count++;
            }
        }
        return count == 0 ? null : new Rgb((int) (red / count), (int) (green / count), (int) (blue / count));
    }

    private enum Slot { EMPTY, LIT, UNKNOWN }

    private record Rgb(int red, int green, int blue) {}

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
            return new Roi(0.830, 0.0985, 0.0156, 0.005, 0.012);
        }
    }

    /** RGB thresholds for the provisional blue and dark slot colors. */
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

        public static ColorRules initial() {
            // Thresholds mirror the conservative offline candidate extractor.
            return new ColorRules(190, 155, 35, 55, 150, 100, 30, 30,
                    170, 110, 160);
        }

        private Slot classify(Rgb color) {
            int blueRedGap = color.blue() - color.red();
            if (color.blue() > litBlueMinimum && color.green() > litGreenMinimum
                    && blueRedGap > litBlueRedGap) {
                return Slot.LIT;
            }
            if (color.red() >= litGoldRedMinimum && color.green() >= litGoldGreenMinimum
                    && color.blue() <= litGoldBlueMaximum) {
                return Slot.LIT;
            }
            if (color.blue() > emptyBlueMinimumExclusive
                    && color.blue() < emptyBlueMaximumExclusive
                    && color.green() < emptyGreenMaximumExclusive
                    && blueRedGap > emptyBlueRedGap) {
                return Slot.EMPTY;
            }
            return Slot.UNKNOWN;
        }

        private static void validateChannel(int value, String name) {
            if (value < 0 || value > 255) throw new IllegalArgumentException(name + " must be in [0, 255]");
        }
    }
}
