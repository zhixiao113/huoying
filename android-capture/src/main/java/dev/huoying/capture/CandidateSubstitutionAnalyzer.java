package dev.huoying.capture;

import java.util.Arrays;
import java.util.Objects;

/**
 * Candidate-only white-smoke detector for compact RGBA frames.
 *
 * <p>It follows the conservative shape and brightness checks used by the
 * offline replay tool. A positive result is weak visual evidence only. It
 * cannot distinguish substitution smoke from hit effects or other occlusion
 * and must not be used as a confirmed timer trigger.</p>
 */
public final class CandidateSubstitutionAnalyzer {
    public static final double CANDIDATE_CONFIDENCE = 0.40;
    private static final int WIDTH = 320;
    private static final int HEIGHT = 180;
    private static final int CROP_TOP = 26;
    private static final int CROP_BOTTOM = 164;
    private static final int MAX_FRAME_GAP_MS = 250;
    private static final int FLASH_SUPPRESSION_MS = 250;
    // Horizontal radii of the replay detector's 13 x 13 elliptical opening.
    private static final int[] RADII = {0, 3, 4, 5, 6, 6, 6, 6, 6, 5, 4, 3, 0};

    private final boolean[] white = new boolean[WIDTH * (CROP_BOTTOM - CROP_TOP)];
    private final boolean[] visited = new boolean[WIDTH * (CROP_BOTTOM - CROP_TOP)];
    private final int[] queue = new int[WIDTH * (CROP_BOTTOM - CROP_TOP)];
    private final int[] brightness = new int[WIDTH * (CROP_BOTTOM - CROP_TOP)];
    private long blockedUntilMs = -1;
    private long previousTimeMs = -1;
    private double previousCenterX = Double.NaN;
    private double previousCenterY = Double.NaN;

    public record Evidence(boolean candidate, boolean broadFlash, double confidence,
                           double centerX, double centerY, int area) {
        public Evidence {
            if (!Double.isFinite(confidence) || confidence < 0 || confidence > 1) {
                throw new IllegalArgumentException("confidence must be in [0, 1]");
            }
        }
    }

    /** Returns one candidate observation and keeps short temporal state. */
    public synchronized Evidence analyze(CapturedFrame frame) {
        Objects.requireNonNull(frame, "frame");
        byte[] pixels = frame.data();
        if (frame.pixelFormat() != PixelFormat.RGBA_8888 || frame.width() != WIDTH
                || frame.height() != HEIGHT || pixels.length != WIDTH * HEIGHT * 4) {
            resetTemporalState();
            return new Evidence(false, false, 0, Double.NaN, Double.NaN, 0);
        }
        long now = frame.capturedAtMs();
        if (previousTimeMs >= 0 && now - previousTimeMs > MAX_FRAME_GAP_MS) {
            previousCenterX = Double.NaN;
            previousCenterY = Double.NaN;
        }
        previousTimeMs = now;

        int cropHeight = CROP_BOTTOM - CROP_TOP;
        int whiteCount = 0;
        for (int y = 0; y < cropHeight; y++) {
            int sourceRow = (y + CROP_TOP) * WIDTH * 4;
            int maskRow = y * WIDTH;
            for (int x = 0; x < WIDTH; x++) {
                int offset = sourceRow + x * 4;
                int red = pixels[offset] & 0xff;
                int green = pixels[offset + 1] & 0xff;
                int blue = pixels[offset + 2] & 0xff;
                int max = Math.max(red, Math.max(green, blue));
                int min = Math.min(red, Math.min(green, blue));
                int saturation = max == 0 ? 0 : (max - min) * 255 / max;
                boolean isWhite = saturation <= 35 && max >= 192;
                int index = maskRow + x;
                white[index] = isWhite;
                if (isWhite) whiteCount++;
            }
        }

        double whiteFraction = whiteCount / (double) white.length;
        if (whiteFraction > 0.40) {
            blockedUntilMs = now + FLASH_SUPPRESSION_MS;
            previousCenterX = Double.NaN;
            previousCenterY = Double.NaN;
            return new Evidence(false, true, 0, Double.NaN, Double.NaN, whiteCount);
        }
        if (now <= blockedUntilMs) {
            previousCenterX = Double.NaN;
            previousCenterY = Double.NaN;
            return new Evidence(false, false, 0, Double.NaN, Double.NaN, 0);
        }

        // Damage digits and lightning can connect an otherwise compact cloud
        // to a large flash. Leave ordinary, low-coverage frames unchanged.
        if (whiteFraction > 0.12) openWhiteMask();
        Arrays.fill(visited, false);
        Candidate best = null;
        for (int index = 0; index < white.length; index++) {
            if (!white[index] || visited[index]) continue;
            Candidate candidate = component(index, pixels);
            if (candidate != null && (best == null || candidate.area() > best.area())) best = candidate;
        }
        boolean candidate = best != null && (Double.isNaN(previousCenterX)
                || Math.hypot(best.centerX() - previousCenterX, best.centerY() - previousCenterY) < 32);
        if (best == null || !candidate) {
            previousCenterX = Double.NaN;
            previousCenterY = Double.NaN;
            return new Evidence(false, false, 0, best == null ? Double.NaN : best.centerX(),
                    best == null ? Double.NaN : best.centerY(), best == null ? 0 : best.area());
        }
        previousCenterX = best.centerX();
        previousCenterY = best.centerY();
        return new Evidence(true, false, CANDIDATE_CONFIDENCE,
                best.centerX(), best.centerY(), best.area());
    }

    private void openWhiteMask() {
        // Before flood fill the queue is free to store the white run ending at each pixel.
        for (int row = 0; row < white.length; row += WIDTH) {
            int run = 0;
            for (int i = row; i < row + WIDTH; i++) {
                run = white[i] ? run + 1 : 0;
                queue[i] = run;
            }
        }
        // Rebuild the union of all ellipses that fit entirely in the original
        // mask. Clip at the crop boundary, including smoke cut off by the HUD.
        Arrays.fill(white, false);
        int radius = RADII.length / 2;
        for (int center = 0; center < queue.length; center++) {
            if (queue[center] == 0) continue;
            int x = center % WIDTH;
            int row = center - x;
            if (!fitsEllipse(row, x, radius)) continue;
            // Adjacent centers have overlapping spans. Write each span once per run.
            int endX = x;
            while (endX + 1 < WIDTH && fitsEllipse(row, endX + 1, radius)) endX++;
            center = row + endX;
            for (int dy = -radius; dy <= radius; dy++) {
                int start = row + dy * WIDTH;
                if (start < 0 || start >= white.length) continue;
                int dx = RADII[dy + radius];
                Arrays.fill(white, start + Math.max(0, x - dx),
                        start + Math.min(WIDTH, endX + dx + 1), true);
            }
        }
    }

    private boolean fitsEllipse(int row, int x, int radius) {
        for (int dy = -radius; dy <= radius; dy++) {
            int start = row + dy * WIDTH;
            if (start < 0 || start >= white.length) continue;
            int dx = RADII[dy + radius];
            int left = Math.max(0, x - dx);
            int right = Math.min(WIDTH - 1, x + dx);
            if (queue[start + right] < right - left + 1) return false;
        }
        return true;
    }

    private Candidate component(int start, byte[] pixels) {
        int head = 0;
        int tail = 0;
        queue[tail++] = start;
        visited[start] = true;
        int minX = WIDTH;
        int minY = CROP_BOTTOM - CROP_TOP;
        int maxX = -1;
        int maxY = -1;
        long sumX = 0;
        long sumY = 0;
        long sumBrightness = 0;
        long sumBrightnessSquared = 0;
        int count = 0;
        while (head < tail) {
            int index = queue[head++];
            int x = index % WIDTH;
            int y = index / WIDTH;
            minX = Math.min(minX, x);
            minY = Math.min(minY, y);
            maxX = Math.max(maxX, x);
            maxY = Math.max(maxY, y);
            sumX += x;
            sumY += y;
            int sourceOffset = ((y + CROP_TOP) * WIDTH + x) * 4;
            int value = Math.max(pixels[sourceOffset] & 0xff,
                    Math.max(pixels[sourceOffset + 1] & 0xff, pixels[sourceOffset + 2] & 0xff));
            brightness[count++] = value;
            sumBrightness += value;
            sumBrightnessSquared += (long) value * value;
            int left = Math.max(0, x - 1);
            int right = Math.min(WIDTH - 1, x + 1);
            int top = Math.max(0, y - 1);
            int bottom = Math.min(CROP_BOTTOM - CROP_TOP - 1, y + 1);
            for (int nextY = top; nextY <= bottom; nextY++) {
                int row = nextY * WIDTH;
                for (int nextX = left; nextX <= right; nextX++) {
                    int next = row + nextX;
                    if (white[next] && !visited[next]) {
                        visited[next] = true;
                        queue[tail++] = next;
                    }
                }
            }
        }

        int width = maxX - minX + 1;
        int height = maxY - minY + 1;
        if (count < 900 || count > 4400 || width <= 0 || height <= 0
                || count < 0.38 * width * height) return null;
        double centerX = sumX / (double) count;
        double centerY = sumY / (double) count;
        double ratio = width / (double) height;
        boolean clipped = minY == 0 && centerX >= 80 && centerX <= 240
                && height >= 24 && height <= 40 && ratio > 1.85 && ratio <= 3;
        if (minY == 0 && !clipped) return null;
        if (!(clipped || 0.55 <= ratio && ratio <= 1.85)) return null;

        Arrays.sort(brightness, 0, count);
        double median = count % 2 == 0
                ? (brightness[count / 2 - 1] + brightness[count / 2]) / 2.0
                : brightness[count / 2];
        double mean = sumBrightness / (double) count;
        double variance = Math.max(0, sumBrightnessSquared / (double) count - mean * mean);
        double spread = Math.sqrt(variance);
        boolean bright = (clipped || 0.8 <= ratio && ratio <= 1.25)
                && count >= 1100 && count >= 0.5 * width * height;
        if (!(222 <= median && median <= 248 && spread <= 16)
                && !(bright && median > 248 && spread <= 10)) return null;
        return new Candidate(centerX, centerY, count);
    }

    private void resetTemporalState() {
        blockedUntilMs = -1;
        previousTimeMs = -1;
        previousCenterX = Double.NaN;
        previousCenterY = Double.NaN;
    }

    private record Candidate(double centerX, double centerY, int area) {}
}
