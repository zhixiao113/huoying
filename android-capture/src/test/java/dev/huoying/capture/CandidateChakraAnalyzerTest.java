package dev.huoying.capture;

import dev.huoying.recognition.ChakraObservation;
import dev.huoying.recognition.ChakraRule;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CandidateChakraAnalyzerTest {
    private static final CandidateChakraAnalyzer.Roi ROI =
            new CandidateChakraAnalyzer.Roi(0.20, 0.30, 0.10, 0.04, 0.08);
    private static final CandidateChakraAnalyzer.ColorRules COLORS =
            CandidateChakraAnalyzer.ColorRules.initial();
    private static final CandidateChakraAnalyzer ANALYZER =
            new CandidateChakraAnalyzer(ROI, COLORS);

    @Test
    void readsContiguousLitSlotsAsCandidateRatio() {
        byte[] pixels = solid(100, 100, 0xff);
        paintSlots(pixels, 100, new int[][] {
                {30, 50, 92}, {30, 50, 92}, {140, 220, 240}, {140, 220, 240}
        });

        ChakraObservation result = ANALYZER.analyze(
                new CapturedFrame(123, 100, 100, PixelFormat.RGBA_8888, pixels), 2);

        assertNotNull(result);
        assertEquals(2, result.round());
        assertEquals(123, result.capturedAtMs());
        assertEquals(0.5, result.fillRatio());
        assertEquals(CandidateChakraAnalyzer.CANDIDATE_CONFIDENCE, result.confidence());
        assertTrue(result.confidence() < ChakraRule.initial().minConfidence());
    }

    @Test
    void rejectsUnknownColorsNonContiguousSlotsAndUniformScreens() {
        byte[] pixels = solid(100, 100, 0xff);
        paintSlots(pixels, 100, new int[][] {
                {140, 220, 240}, {30, 50, 92}, {30, 50, 92}, {30, 50, 92}
        });
        assertNull(ANALYZER.analyze(frame(pixels), 1));

        pixels = solidColor(100, 100, 140, 220, 240, 0xff);
        assertNull(ANALYZER.analyze(frame(pixels), 1));

        pixels = solid(100, 100, 0xff);
        paintSlots(pixels, 100, new int[][] {
                {10, 10, 10}, {10, 10, 10}, {140, 220, 240}, {140, 220, 240}
        });
        assertNull(ANALYZER.analyze(frame(pixels), 1));
    }

    @Test
    void rejectsSingleGlintOnHealthBarAndMixedPortraitColors() {
        var bar = solidColor(100, 100, 216, 120, 50, 255);
        paintSlots(bar, 100, new int[][] {
                {221, 132, 62}, {220, 126, 56}, {250, 213, 128}, {216, 105, 48}
        });
        assertNull(ANALYZER.analyze(frame(bar), 1));
        var portrait = solid(100, 100, 255);
        paintSlots(portrait, 100, new int[][] {
                {48, 71, 131}, {58, 74, 109}, {88, 38, 9}, {245, 213, 199}
        });
        assertNull(ANALYZER.analyze(frame(portrait), 1));
    }

    @Test
    void supportsCustomColorThresholdsAndRejectsInvalidFrames() {
        var customColors = new CandidateChakraAnalyzer.ColorRules(100, 100, 10, 10, 80, 80, 10, 10);
        var custom = new CandidateChakraAnalyzer(ROI, customColors);
        byte[] pixels = solid(100, 100, 0xff);
        paintSlots(pixels, 100, new int[][] {
                {20, 30, 50}, {20, 30, 50}, {40, 120, 150}, {40, 120, 150}
        });
        assertNotNull(custom.analyze(frame(pixels), 1));

        assertNull(ANALYZER.analyze(new CapturedFrame(1, 100, 100, PixelFormat.PNG, pixels), 1));
        assertNull(ANALYZER.analyze(new CapturedFrame(1, 100, 100, PixelFormat.RGBA_8888,
                new byte[8]), 1));
        assertThrows(IllegalArgumentException.class, () -> ANALYZER.analyze(frame(pixels), 0));
    }

    @Test
    void acceptsGoldFullStateAsCandidateWhenGapsAreDistinct() {
        byte[] pixels = solid(100, 100, 0xff);
        paintSlots(pixels, 100, new int[][] {
                {220, 180, 50}, {220, 180, 50}, {220, 180, 50}, {220, 180, 50}
        });

        ChakraObservation result = ANALYZER.analyze(frame(pixels), 1);

        assertNotNull(result);
        assertEquals(1.0, result.fillRatio());
    }

    @Test
    void defaultRoiUsesCalibratedXiaomiHudCoordinates() {
        var roi = CandidateChakraAnalyzer.Roi.initial();
        assertEquals(2173, Math.round(roi.firstCenterX() * 2670));
        assertEquals(2275, Math.round((roi.firstCenterX() + 3 * roi.horizontalSpacing()) * 2670));
        assertEquals(136, Math.round(roi.centerY() * 1200));
    }

    private static CapturedFrame frame(byte[] pixels) {
        return new CapturedFrame(1, 100, 100, PixelFormat.RGBA_8888, pixels);
    }

    private static byte[] solid(int width, int height, int alpha) {
        byte[] pixels = new byte[width * height * 4];
        for (int i = 0; i < pixels.length; i += 4) pixels[i + 3] = (byte) alpha;
        return pixels;
    }

    private static byte[] solidColor(int width, int height, int red, int green, int blue, int alpha) {
        byte[] pixels = new byte[width * height * 4];
        for (int i = 0; i < pixels.length; i += 4) {
            pixels[i] = (byte) red;
            pixels[i + 1] = (byte) green;
            pixels[i + 2] = (byte) blue;
            pixels[i + 3] = (byte) alpha;
        }
        return pixels;
    }

    private static void paintSlots(byte[] pixels, int width, int[][] colors) {
        for (int i = 0; i < colors.length; i++) {
            int centerX = (int) Math.round((ROI.firstCenterX() + i * ROI.horizontalSpacing()) * width);
            int centerY = (int) Math.round(ROI.centerY() * width);
            int halfWidth = Math.max(1, (int) Math.round(ROI.patchWidth() * width / 2.0));
            int halfHeight = Math.max(1, (int) Math.round(ROI.patchHeight() * width / 2.0));
            for (int y = centerY - halfHeight; y < centerY + halfHeight; y++) {
                for (int x = centerX - halfWidth; x < centerX + halfWidth; x++) {
                    int offset = (y * width + x) * 4;
                    pixels[offset] = (byte) colors[i][0];
                    pixels[offset + 1] = (byte) colors[i][1];
                    pixels[offset + 2] = (byte) colors[i][2];
                }
            }
        }
    }
}
