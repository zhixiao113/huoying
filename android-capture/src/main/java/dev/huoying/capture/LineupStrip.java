package dev.huoying.capture;

import java.nio.ByteBuffer;

/** Six settled blue/red loading cards. All offsets use a 600-high visible game. */
public final class LineupStrip {
    private final BattleViewport view;
    private final int center;
    private final int step;

    private LineupStrip(BattleViewport view, int center) {
        this.view = view;
        this.center = center;
        step = Math.min(view.scale(360), view.width()/6);
    }

    private static int color(int rgb) { return (rgb >> 16) - (rgb & 255); }

    /** Borrowed plane, valid only during the current ImageReader callback. */
    public static LineupStrip locate(ByteBuffer plane, int w, int h, int row, int pixel) {
        BattleViewport v = BattleViewport.locate(plane, w, h, row, pixel);
        if (v == null || v.width() < 1.70*v.height()) return null;
        int mid = v.width()/2;
        // The boundary may be a few pixels off center after video encoding or scaling.
        int blue = -1, red = -1;
        for (int x = mid-v.scale(60); x <= mid+v.scale(60); x++) {
            int tint = color(v.rgb(x,v.scale(816))) + color(v.rgb(x,v.scale(832)));
            if (tint < -75) blue = x;
            if (blue >= 0 && tint > 75) { red = x; break; }
        }
        if (red < 0 || red-blue > v.scale(22)) return null;
        LineupStrip strip = new LineupStrip(v, (red+blue)/2);
        // A large or settled VS flame reaches the two inner cards.
        int flame = 0;
        for (int y = 439; y <= 475; y += 4) {
            for (int dx = -35; dx <= 35; dx += 5) {
                int c = v.rgb(mid+v.scale(2*dx), v.scale(2*y));
                if ((c >> 16) > 213 && (c & 255) < 95 && ((c >> 8)&255) > 83 && ++flame >= 5) return null;
            }
        }
        for (int i = 0; i < 6; i++) {
            int hits = 0, white = 0;
            for (int x = 8; x < 172; x += 9) {
                int tint = color(strip.rgb(i, x, 410));
                if (i < 3 ? tint < -35 : tint > 35) hits++;
            }
            if (hits < 11) return null;
            // A white fighter name must already be visible in each slot.
            for (int y = 421; y <= 452; y += 3) {
                for (int x = 4; x < 126; x += 3) {
                    int c = strip.rgb(i, x + (i < 3 ? 43 : 6), y);
                    if (white(c) > 150) white++;
                }
            }
            if (white < 4) return null;
        }
        return strip;
    }

    private int rgb(int slot, int x, int y) {
        int px = center + step*(slot-3) + x*step/179;
        return view.rgb(Math.min(view.width()-1, Math.max(0,px)), view.scale(y*2));
    }

    private static int white(int c) {
        return Math.min(c >> 16, Math.min((c >> 8)&255, c&255));
    }

    /** A small private black-on-white sheet, one row per field, in display order. */
    public record Sheet(int[] pixels, boolean[] versions) {
        public static final int WIDTH = 340, ROW = 104;
    }

    public Sheet copy() {
        int[] data = new int[Sheet.WIDTH * Sheet.ROW * 12];
        java.util.Arrays.fill(data, 0xffffffff);
        boolean[] versions = new boolean[6];
        for (int i = 0; i < 6; i++) {
            int x0 = i < 3 ? 44 : 7;
            int yellow = 0;
            for (int x = 0; x < 130; x++) {
                for (int y = 448; y < 469; y++) {
                    int c = rgb(i, x0+x, y);
                    if ((c >> 16) > 145 && ((c >> 8)&255) > 103 && (c&255) < 95) yellow++;
                }
            }
            versions[i] = yellow > 30;
            copyField(data, i, x0, versions[i] ? 415 : 427, false);
            if (versions[i]) copyField(data, i, x0, 446, true);
        }
        return new Sheet(data, versions);
    }

    private void copyField(int[] data, int slot, int left, int top, boolean yellow) {
        int field = slot*2 + (yellow ? 1 : 0);
        int height = yellow ? 46 : 60;
        int offset = (field*Sheet.ROW + (Sheet.ROW-height)/2)*Sheet.WIDTH + 44;
        for (int y = 0; y < height; y++) {
            float sy = (2*top+y)*view.height()/1200f;
            int py = (int)sy;
            for (int x = 0; x < 252; x++) {
                float sx = center + (slot-3)*step + (2*left+x)*step/360f;
                int px = (int)sx;
                if (px < 0 || px+1 >= view.width()) continue;
                float a = sample(px, py, sx-px, yellow);
                float b = sample(px, py+1, sx-px, yellow);
                float ink = a + (b-a)*(sy-py);
                int gray = Math.max(0, Math.min(255, Math.round(yellow ? 440-ink*2.5f : 330-ink*1.5f)));
                data[offset+y*Sheet.WIDTH+x] = 0xff000000 | gray*0x10101;
            }
        }
        if (yellow) trimBrackets(data, field);
    }

    // Brackets can be joined to the first or last character by the OCR engine.
    private static void trimBrackets(int[] data, int field) {
        int start = field*Sheet.ROW*Sheet.WIDTH;
        int first = Sheet.WIDTH, last = -1;
        for (int x = 0; x < Sheet.WIDTH; x++) {
            int ink = 0;
            for (int y = 0; y < Sheet.ROW; y++) {
                if ((data[start+y*Sheet.WIDTH+x]&255) < 170) ink++;
            }
            if (ink < 6) continue;
            first = Math.min(first, x);
            last = x;
        }
        if (last-first < 35) return;
        for (int y = 0; y < Sheet.ROW; y++) {
            int offset = start+y*Sheet.WIDTH;
            java.util.Arrays.fill(data, offset, offset+first+7, 0xffffffff);
            java.util.Arrays.fill(data, offset+last-6, offset+Sheet.WIDTH, 0xffffffff);
        }
    }

    // Use brightness as well as color so chroma subsampling doesn't erase gold strokes.
    private float sample(int x, int y, float dx, boolean yellow) {
        int a = intensity(view.rgb(x,y), yellow);
        return a + dx*(intensity(view.rgb(x+1,y), yellow)-a);
    }

    private static int intensity(int c, boolean yellow) {
        return yellow ? (55*((c>>8)&255) + 45*(c>>16) - 28*(c&255))/100 : white(c);
    }
}
