package dev.huoying.capture;

import java.nio.ByteBuffer;
import java.util.List;

/** Matches a known nickname on the VS screen or battle HUD without transcribing either name. */
public final class VersusNameMatcher {
    public enum Result { OUTSIDE, UNKNOWN, LEFT, RIGHT, BATTLE_LEFT, BATTLE_RIGHT }
    public enum Scan { OUTSIDE, VS, HEALTH_BARS, BRACKETED_NAME }
    private Scan lastScan = Scan.OUTSIDE;

    /** Last sampling stage, for diagnostics without retaining any recognized text. */
    public Scan lastScan() { return lastScan; }
    private static final int GRID = 16;
    private static final int BAND = 50;
    private static final int WIDTH = 480;
    private static final int HUD_WIDTH = 900;
    private static final int HUD_HEIGHT = 39;
    private final List<Glyph> glyphs;
    private final float advance;
    private final boolean[] band = new boolean[HUD_WIDTH * BAND];
    private final int[] columns = new int[HUD_WIDTH];
    private final BattleClock partialBarClock = new BattleClock();

    /** Reference font is rendered at 40 px on a 1200 px high canvas. */
    public static final class Glyph {
        private final float advance;
        private final double[] features;

        public Glyph(float advance, boolean[] ink, int width, int height) {
            if (advance <= 0 || ink.length != width * height) throw new IllegalArgumentException();
            this.advance = advance;
            features = describe(ink, width, height, 0, width);
        }
    }

    public VersusNameMatcher(List<Glyph> glyphs) {
        this.glyphs = List.copyOf(glyphs);
        float total = 0;
        for (Glyph glyph : glyphs) total += glyph.advance;
        advance = total;
    }

    public Result read(ByteBuffer rgba, int width, int height, int rowStride, int pixelStride) {
        return read(rgba, width, height, rowStride, pixelStride, true);
    }

    public Result read(ByteBuffer rgba, int width, int height, int rowStride, int pixelStride,
                       boolean allowBattle) {
        return read(rgba, width, height, rowStride, pixelStride, allowBattle, -1);
    }

    public Result read(ByteBuffer rgba, int width, int height, int rowStride, int pixelStride,
                       boolean allowBattle, long now) {
        return read(rgba,width,height,rowStride,pixelStride,allowBattle,now,false);
    }

    public Result read(ByteBuffer rgba, int width, int height, int rowStride, int pixelStride,
                       boolean allowBattle, long now, boolean settledCards) {
        lastScan = Scan.OUTSIDE;
        if (width <= height || height < 360) return Result.OUTSIDE;
        RgbaFrameCopier.validateLayout(rgba, width, height, rowStride, pixelStride);
        // Projection scaling may add black bars on either axis. Measure the visible rectangle
        // before mapping any HUD coordinates. Sparse samples ignore isolated navigation icons.
        int top = inset(rgba, width, height, pixelStride, rowStride, false);
        int bottom = inset(rgba, width, height, pixelStride, rowStride, true);
        int start = inset(rgba, height, width, rowStride, pixelStride, false);
        int end = inset(rgba, height, width, rowStride, pixelStride, true);
        if (top < 0 || bottom < 0 || start < 0 || end < 0) return Result.OUTSIDE;
        width -= start + end;
        height -= top + bottom;
        if (width < 1.5 * height || height < 360) return Result.OUTSIDE;
        rgba = rgba.duplicate();
        rgba.position(rgba.position() + top * rowStride + start * pixelStride);
        // Blue and red team strips above the nickname panels, plus the warm central VS emblem.
        int blue = 0, red = 0, gold = 0;
        for (int i = 0; i < 10; i++) {
            int y = (i % 2 == 0 ? 827 : 935) * height / 1200;
            int x = (400 + i * 82) * width / 2670;
            int l = rgba.position() + y * rowStride + x * pixelStride;
            int r = rgba.position() + y * rowStride + (width - 1 - x) * pixelStride;
            if ((rgba.get(l + 2) & 255) - (rgba.get(l) & 255) > 38) blue++;
            if ((rgba.get(r) & 255) - (rgba.get(r + 2) & 255) > 38) red++;
            int v = rgba.position() + (970 + i * 15) * height / 1200 * rowStride + width / 2 * pixelStride;
            if ((rgba.get(v) & 255) > 180 && (rgba.get(v) & 255) - (rgba.get(v + 2) & 255) > 45) gold++;
        }
        if (!settledCards && (blue < 6 || red < 6 || gold < 3)) {
            if (!allowBattle || glyphs.isEmpty()) return Result.OUTSIDE;
            int bars = visibleBars(rgba, width, height, rowStride, pixelStride);
            // Near a KO the losing side can have too little orange left to sample.
            // A confirmed live clock can replace one bar, never the nickname match.
            if (bars == 0 || bars == 1 && (now < 0 || partialBarClock.read(
                    new BattleViewport(rgba, rowStride, pixelStride, 0, 0, width, height), now) <= 0)) {
                return Result.OUTSIDE;
            }
            lastScan = Scan.HEALTH_BARS;
            double left = battleScore(rgba, width, height, rowStride, pixelStride, 300);
            double right = battleScore(rgba, width, height, rowStride, pixelStride, 1470);
            if (Math.max(left, right) < 0.60 || Math.min(left, right) >= 0.48) return Result.OUTSIDE;
            return left > right ? Result.BATTLE_LEFT : Result.BATTLE_RIGHT;
        }
        lastScan = Scan.VS;
        if (glyphs.isEmpty()) return Result.UNKNOWN;
        // Some renderers stretch the whole layout, others keep square characters at a fixed
        // height and pin the name panels to the edges. Try both without preferring a side.
        int panel = Math.round(WIDTH * width / 2670f);
        int fixed = Math.round(WIDTH * height / 1200f);
        double left = score(rgba, width, height, rowStride, pixelStride, true, panel);
        double right = score(rgba, width, height, rowStride, pixelStride, false, panel);
        if (Math.abs(fixed - panel) > 2) {
            left = Math.max(left, score(rgba, width, height, rowStride, pixelStride, true, fixed));
            right = Math.max(right, score(rgba, width, height, rowStride, pixelStride, false, fixed));
        }
        if (Math.max(left, right) < 0.60 || Math.min(left, right) >= 0.48) return Result.UNKNOWN;
        return left > right ? Result.LEFT : Result.RIGHT;
    }

    static int inset(ByteBuffer plane, int length, int depth, int along, int across, boolean reverse) {
        for (int i = 0; i <= depth / 4; i += 2) {
            int base = plane.position() + (reverse ? depth - 1 - i : i) * across;
            int visible = 0;
            for (int j = 1; j < 12; j++) {
                int p = base + j * length / 12 * along;
                if (((plane.get(p) | plane.get(p + 1) | plane.get(p + 2)) & 0xf0) != 0
                        && ++visible >= 3) return i;
            }
        }
        return -1;
    }

    static boolean healthBars(ByteBuffer plane, int w, int h, int row, int pixel) {
        return visibleBars(plane, w, h, row, pixel) == 2;
    }

    private static int visibleBars(ByteBuffer plane, int w, int h, int row, int pixel) {
        int base = plane.position() + 101 * h / 1200 * row;
        int bars = 0;
        for (int side = 0; side < 2; side++) {
            int hits = 0;
            for (int i = 0; i < 10; i++) {
                int x = (370 + i * 37) * w / 2670;
                int p = base + (side == 0 ? x : w - 1 - x) * pixel;
                int r = plane.get(p) & 255, g = plane.get(p+1) & 255, b = plane.get(p+2) & 255;
                if (r > 175 && r - g > 80 && g - b > 20) hits++;
            }
            if (hits >= 3) bars++;
        }
        return bars;
    }

    private void sample(ByteBuffer plane, int h, int row, int pixel, int start, int panel, int top,
                        int width, int height, int threshold) {
        java.util.Arrays.fill(columns, 0);
        for (int y = 0; y < height; y++) {
            int base = plane.position() + (top + y) * h / 1200 * row;
            for (int x = 0; x < width; x++) {
                int pos = base + (start + x * panel / width) * pixel;
                int r = plane.get(pos) & 255, g = plane.get(pos + 1) & 255, b = plane.get(pos + 2) & 255;
                int min = Math.min(r, Math.min(g, b));
                boolean white = min > threshold && Math.max(r, Math.max(g, b)) - min < 49;
                band[y * width + x] = white;
                if (white) columns[x]++;
            }
        }
    }

    // The HUD shows ninja[variant](nickname). A parenthesis is a thin curved stroke.
    // The lower end can be covered by a reserve portrait, so check the upper arc.
    private char parenthesis(int start, int end) {
        if (end - start < 3 || end - start > 11) return 0;
        int upper = 0, middle = 0, upperRows = 0, middleRows = 0;
        int capWidth = 0, stemWidth = 0;
        for (int y = 6; y < 24; y++) {
            int sum = 0, n = 0;
            for (int x = start; x < end; x++) {
                if (band[y * HUD_WIDTH + x]) { sum += x; n++; }
            }
            if (n == 0) continue;
            if (y < 13) {
                capWidth = Math.max(capWidth, n);
                upper += sum * 10 / n;
                upperRows++;
            } else if (y >= 18) {
                stemWidth = Math.max(stemWidth, n);
                middle += sum * 10 / n;
                middleRows++;
            }
        }
        // Square brackets around the ninja variant have a wide horizontal cap.
        if (upperRows < 4 || middleRows < 4 || capWidth > stemWidth + 2) return 0;
        int bend = upper / upperRows - middle / middleRows;
        return bend >= 8 ? '(' : bend <= -3 ? ')' : 0;
    }

    private double battleScore(ByteBuffer plane, int w, int h, int row, int pixel, int x0) {
        int start = x0 * w / 2670, panel = HUD_WIDTH * w / 2670;
        sample(plane, h, row, pixel, start, panel, 46, HUD_WIDTH, HUD_HEIGHT, 155);
        double score = bracketedName();
        // Downsampling can join adjacent strokes. Retry with only the brighter core of each stroke.
        if (score >= 0.60 || panel >= HUD_WIDTH) return score;
        sample(plane, h, row, pixel, start, panel, 46, HUD_WIDTH, HUD_HEIGHT, 180);
        return Math.max(score, bracketedName());
    }

    private double bracketedName() {
        int first = -1, last = -1, nameStart = -1, nameEnd = -1;
        for (int x = 0; x < HUD_WIDTH;) {
            if (columns[x] < 2) { x++; continue; }
            int start = x;
            while (x < HUD_WIDTH && columns[x] >= 2) x++;
            char mark = parenthesis(start, x);
            if (mark == '(' && first < 0) {
                first = x;
            } else if (mark == ')' && first >= 0 && last >= first) {
                nameStart = first;
                nameEnd = last;
                first = -1;
            }
            last = x - 1;
        }
        if (nameStart < 0) return 0;
        lastScan = Scan.BRACKETED_NAME;
        while (nameStart <= nameEnd && columns[nameStart] < 2) nameStart++;
        return compare(nameStart, nameEnd, HUD_WIDTH, HUD_HEIGHT, advance * 0.93);
    }

    private double score(ByteBuffer plane, int w, int h, int row, int pixel, boolean left, int panel) {
        // The animated panels settle at slightly different heights. A clipped row can
        // lose a whole stroke. Retry lower crops without lowering the match threshold.
        double best = scoreAt(plane,w,h,row,pixel,left,panel,1088);
        if (best < 0.60) best = Math.max(best, scoreAt(plane,w,h,row,pixel,left,panel,1100));
        if (best < 0.60) best = Math.max(best, scoreAt(plane,w,h,row,pixel,left,panel,1110));
        return best;
    }

    private double scoreAt(ByteBuffer plane, int w, int h, int row, int pixel, boolean left, int panel, int top) {
        // Read from the avatar towards the outer edge. Never include the yellow level badge.
        sample(plane, h, row, pixel, left ? 0 : w - panel, panel, top, WIDTH, BAND, 155);
        int first = WIDTH, last = -1;
        for (int i = 0; i < WIDTH; i++) {
            int x = left ? WIDTH - 1 - i : i;
            if (columns[x] >= 2) {
                first = Math.min(first, x);
                last = Math.max(last, x);
            } else if (last >= 0 && (left ? first - x : x - last) > 15) break;
        }
        return compare(first, last, WIDTH, BAND, advance);
    }

    /** Compare one already segmented field with locally rendered reference glyphs. */
    public double cardScore(LineupStrip.Sheet sheet, int field) {
        double score = cardScore(sheet, field, 155);
        return score >= 0.65 ? score : Math.max(score, cardScore(sheet, field, 110));
    }

    private double cardScore(LineupStrip.Sheet sheet, int field, int threshold) {
        int width = LineupStrip.Sheet.WIDTH, height = BAND;
        int start = (field*LineupStrip.Sheet.ROW + (LineupStrip.Sheet.ROW-height)/2)*width;
        int first = width, last = -1;
        for (int x = 0; x < width; x++) {
            columns[x] = 0;
            for (int y = 0; y < height; y++) {
                int k = y*width+x;
                band[k] = (sheet.pixels()[start+k]&255) < threshold;
                if (band[k]) columns[x]++;
            }
            if (columns[x] >= 3) {
                first = Math.min(first, x);
                last = x;
            }
        }
        return compare(first,last,width,height,advance*(field%2 == 0 ? 1 : 0.75));
    }

    private double compare(int first, int last, int width, int height, double expected) {
        int span = last - first + 1;
        if (span < expected * 0.86 - 5 || span > expected * 1.11 + 2) return 0;
        double total = 0;
        float used = 0;
        int from = first;
        for (Glyph glyph : glyphs) {
            used += glyph.advance;
            int to = first + Math.round(span * used / advance);
            if (to <= last) {
                // Find a nearby gap rather than splitting a stroke because of font spacing.
                int cut = to;
                for (int x = Math.max(from + 1, to - 4); x <= Math.min(last, to + 4); x++) {
                    if (columns[x] * 5 + Math.abs(x - to) < columns[cut] * 5 + Math.abs(cut - to)) cut = x;
                }
                to = cut;
            }
            double[] actual = describe(band, width, height, from, to);
            if (actual == null || glyph.features == null) return 0;
            double similarity = 0;
            for (int k = 0; k < actual.length; k++) similarity += actual[k] * glyph.features[k];
            // A shared prefix must not compensate for an unrelated character.
            if (similarity < 0.45) return 0;
            total += similarity;
            from = to;
        }
        return total / glyphs.size();
    }

    // Crop to ink, pool stroke density and normalize it to compare across fonts and screen scales.
    private static double[] describe(boolean[] ink, int width, int height, int from, int to) {
        int x0 = to, x1 = -1, y0 = height, y1 = -1;
        for (int y = 0; y < height; y++) {
            for (int x = from; x < to; x++) {
                if (!ink[y * width + x]) continue;
                x0 = Math.min(x0, x);
                x1 = Math.max(x1, x);
                y0 = Math.min(y0, y);
                y1 = Math.max(y1, y);
            }
        }
        if (x1 < x0 || y1 < y0) return null;
        double[] cells = new double[GRID * GRID];
        for (int y = 0; y < GRID * 4; y++) {
            int sy = y0 + (2 * y + 1) * (y1 - y0 + 1) / (GRID * 8);
            for (int x = 0; x < GRID * 4; x++) {
                int sx = x0 + (2 * x + 1) * (x1 - x0 + 1) / (GRID * 8);
                if (ink[sy * width + sx]) cells[y / 4 * GRID + x / 4]++;
            }
        }
        double[] result = new double[cells.length];
        double sum = 0, energy = 0;
        for (int i = 0; i < cells.length; i++) {
            int x = i % GRID, y = i / GRID;
            int a = x == 0 ? 1 : -1, b = x == GRID - 1 ? -1 : 1;
            int c = y == 0 ? GRID : -GRID, d = y == GRID - 1 ? -GRID : GRID;
            result[i] = 4 * cells[i] + 2 * (cells[i+a] + cells[i+b] + cells[i+c] + cells[i+d])
                    + cells[i+a+c] + cells[i+a+d] + cells[i+b+c] + cells[i+b+d];
            sum += result[i];
        }
        for (int i = 0; i < result.length; i++) {
            result[i] -= sum / result.length;
            energy += result[i] * result[i];
        }
        if (energy == 0) return null;
        double norm = Math.sqrt(energy);
        for (int i = 0; i < result.length; i++) result[i] /= norm;
        return result;
    }
}
