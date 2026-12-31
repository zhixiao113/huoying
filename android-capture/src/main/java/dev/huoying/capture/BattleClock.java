package dev.huoying.capture;

import java.util.Arrays;

/** Read only the central timer. Never use its presence alone to enter battle. */
public final class BattleClock {
    // 5 x 7 grids of relative ink density, measured from integer digits in a local replay.
    private static final String[] DENSITY = {
            "00582049842970578103950038500327550", "00686169971294005600082002900039400",
            "16972698788702822062004101637447331", "59850795641217202751000280038607840",
            "02850069400961035401737350070001800", "48410698857300075761640550049302830",
            "01795089504971078442840046301516551", "67355940876247000710034000730007400",
            "58971843874504206610045302605047520", "06983560588105854266001810062003100"
    };
    private static final int W = 168, H = 82;
    private final boolean[] mask = new boolean[W * H];
    private final boolean[] decimalMask = new boolean[W * H];
    private final int[] offsets = new int[W];
    private final int[] queue = new int[W * H];
    private final int[] cells = new int[35];
    private int pending = -1;
    private long pendingAt;
    private int confirmed = -1;
    private long confirmedAt;
    private long nextScan;
    private int current = -1;

    /** After a timeout, do not automatically reselect a side on the frozen zero screen. */
    public boolean positive(java.nio.ByteBuffer plane, int w, int h, int row, int pixel, long now) {
        int seconds = read(BattleViewport.locate(plane, w, h, row, pixel), now);
        // A frozen zero belongs to the old battle. It must not block the next 60 as a jump.
        if (seconds == 0) reset();
        return seconds > 0;
    }

    public void reset() {
        current = pending = confirmed = -1;
        nextScan = 0;
    }

    int read(BattleViewport view, long now) {
        if (view == null) return confirm(-1, now);
        if (now < nextScan) return current;
        nextScan = now + 80;
        sampleDigits(view);
        int seconds = recognize(mask, false);
        if (seconds < 0) seconds = recognize(decimalMask, true);
        return confirm(seconds, now);
    }

    int confirm(int value, long now) {
        current = -1;
        if (value >= 0 && value == pending && now > pendingAt && now - pendingAt <= 350) {
            long elapsed = now - confirmedAt;
            // Allow a stopped clock and resync after occlusion. Reject a jump straight to zero.
            if (confirmed < 0 || elapsed > 2500 || (value <= confirmed && confirmed - value <= 1 + elapsed / 700)) {
                current = confirmed = value;
                confirmedAt = now;
            }
        }
        pending = value;
        pendingAt = now;
        return current;
    }

    // Read only the clock strip. A bulk row read avoids thousands of direct-buffer calls
    // and both digit classifiers use exactly the same sampled pixels.
    private void sampleDigits(BattleViewport v) {
        var pixels = v.plane().duplicate();
        int base = pixels.position() + v.top() * v.row();
        int left = v.width() / 2 + v.scale(2 - W);
        for (int x = 1; x < W-1; x++) {
            offsets[x] = (v.width() / 2 + v.scale(2*x - W) - left) * v.pixel();
        }
        byte[] strip = new byte[offsets[W-2] + 3];
        int previous = -1;
        for (int y = 1; y < H-1; y++) {
            int line = v.scale(58 + 2*y);
            if (line == previous) {
                System.arraycopy(mask, (y-1)*W, mask, y*W, W);
                System.arraycopy(decimalMask, (y-1)*W, decimalMask, y*W, W);
                continue;
            }
            previous = line;
            pixels.position(base + line * v.row() + (v.left() + left) * v.pixel());
            pixels.get(strip);
            for (int x = 1; x < W-1; x++) {
                int i = offsets[x];
                int r = strip[i] & 255, g = strip[i+1] & 255, b = strip[i+2] & 255;
                mask[y*W+x] = r > 205 && g > 205 && b > 205;
                decimalMask[y*W+x] = r > 165 && r >= g-15 && r >= b-15;
            }
        }
    }

    private int recognize(boolean[] mask, boolean decimal) {
        int first = -1, second = -1, third = -1, firstEnd = 0, secondEnd = 0;
        boolean point = false;
        for (int start = W; start < mask.length-W; start++) {
            if (!mask[start]) continue;
            mask[start] = false;
            queue[0] = start;
            int count = 1, l = W, t = H, r = 0, b = 0;
            for (int j = 0; j < count; j++) {
                int pos = queue[j], x = pos % W, y = pos / W;
                l = Math.min(l, x); r = Math.max(r, x);
                t = Math.min(t, y); b = Math.max(b, y);
                for (int offset : NEIGHBORS) {
                    int n = pos + offset;
                    if (mask[n]) {
                        mask[n] = false;
                        queue[count++] = n;
                    }
                }
            }
            int w = r-l+1, h = b-t+1;
            if (l <= 1 || r >= W-2 || t <= 1 || b >= H-2) continue;
            int center = (l+r)/2;
            if (decimal && center >= 64 && center <= 90 && b >= 56 && b <= 79
                    && h >= 3 && h <= 9 && w >= 3 && w <= 9) point = true;
            if (h >= 48 && h <= 63 && w >= 21 && w <= 51 && t <= 26 && b >= 58) {
                int digit = match(l, t, w, h, count);
                if (digit < 0) continue;
                if (decimal) {
                    if (center >= 28 && center <= 62) first = digit;
                } else if (center >= 46 && center < 84) {
                    first = digit;
                    firstEnd = r;
                } else if (center >= 84 && center <= 119) {
                    second = digit;
                    secondEnd = l;
                }
            } else if (decimal && h >= 23 && h <= 33 && w >= 10 && w <= 27 && b >= 59 && b <= 79) {
                if (center >= 87 && center < 118) second = match(l,t,w,h,count);
                if (center >= 118 && center <= 150) third = match(l,t,w,h,count);
            }
        }
        if (first < 0 || second < 0) return -1;
        if (decimal) {
            if (!point || third < 0) return -1;
            // Report whole seconds remaining, rounding any fractional time up.
            return first + (second == 0 && third == 0 ? 0 : 1);
        }
        int result = first * 10 + second;
        return secondEnd >= firstEnd && secondEnd-firstEnd < 9 && result >= 10 && result <= 60 ? result : -1;
    }

    private static final int[] NEIGHBORS = {-1, 1, -W, W};

    private int match(int left, int top, int width, int height, int count) {
        Arrays.fill(cells, 0);
        for (int i = 0; i < count; i++) {
            int x = queue[i] % W - left, y = queue[i] / W - top;
            cells[(2*y+1)*7/(2*height)*5 + (2*x+1)*5/(2*width)]++;
        }
        int best = Integer.MAX_VALUE, next = best, result = -1;
        for (int d = 0; d < 10; d++) {
            int error = 0;
            for (int i = 0; i < cells.length; i++) {
                int diff = Math.round(cells[i] * 315f / (width * height)) - (DENSITY[d].charAt(i)-'0');
                error += diff * diff;
            }
            if (error < best) {
                next = best;
                best = error;
                result = d;
            } else next = Math.min(next, error);
        }
        return best <= 78 && next-best >= 22 ? result : -1;
    }
}
