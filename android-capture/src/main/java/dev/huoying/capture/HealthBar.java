package dev.huoying.capture;

import dev.huoying.recognition.BattleEvidence;
import dev.huoying.recognition.BattleEvidence.Health;

/** Measure the contiguous orange core from the portrait inwards, in native pixels. */
final class HealthBar {
    private final boolean left;
    private int baseline = -1, pending = -1;
    private long lastAt;
    private int lastWidth, lastHeight;
    private int center = -1;
    private int origin;
    private int span;
    private boolean whiteTrail;

    HealthBar(boolean left) { this.left = left; }

    int center() { return center; }
    int origin() { return origin; }
    boolean whiteTrail() { return whiteTrail; }

    void reset() {
        center = baseline = pending = -1;
        whiteTrail = false;
    }

    BattleEvidence read(BattleViewport view, int seconds, long now) {
        int area = locate(view) ? measureCore(view, center, origin + view.scale(5),
                origin + span - view.scale(12)) : -1;
        if (area < 0) {
            reset();
            return new BattleEvidence(seconds, -1, Health.UNREADABLE);
        }
        if (now - lastAt > 250 || lastWidth != view.width() || lastHeight != view.height()) {
            baseline = pending = -1;
        }
        lastAt = now;
        lastWidth = view.width();
        lastHeight = view.height();
        int rows = 2 * view.scale(3) + 1;
        // One full column must survive a second frame. Discard changes in either direction on gaps.
        Health state = Health.BASELINE;
        if (baseline >= 0) {
            if (baseline - area >= rows && baseline - pending >= rows && pending >= 0) {
                state = Health.DECREASED;
                baseline = area;
            } else if (Math.abs(baseline - area) < rows) {
                state = Health.STABLE;
            } else if (area > baseline && pending > baseline) {
                baseline = area;
            }
        } else if (pending >= 0 && Math.abs(area-pending) < rows) {
            baseline = area;
            state = Health.STABLE;
        }
        pending = area;
        return new BattleEvidence(seconds, area, state);
    }

    private int rgb(BattleViewport view, int x, int y) {
        return view.rgb(left ? x : view.width()-1-x, y);
    }

    private boolean border(int c) {
        int r = c >> 16, g = c >> 8 & 255, b = c & 255;
        return r >= 24 && r <= 128 && g < 33 && b < 35 && r-g >= 20;
    }

    // Name localization needs only the border, never the amount of orange fill.
    boolean locate(BattleViewport v) {
        if (v == null) return false;
        // The two borders move together during camera shake. Locate each side independently.
        int top = -1, best = 0, y = -1;
        int diameter = 2 * v.scale(9);
        for (int row = v.scale(47); row <= v.scale(116); row++) {
            int upper = borderHits(v, row);
            if (upper < 20) continue;
            // The gold line under a full bar can interrupt the lower stroke.
            for (int offset = -1; offset <= 1; offset++) {
                int lower = borderHits(v, row + diameter + offset);
                int score = upper + lower - Math.abs(offset);
                if (lower >= 13 && score > best) {
                    top = row;
                    y = row + (diameter + offset + 1)/2;
                    best = score;
                }
            }
            if (best == 48) break;
        }
        if (top < 0) return false;
        // Find the outside edge of the upper stroke. The inset excludes both sloping end caps.
        int anchor = v.width()*18/100, start = anchor, end = anchor;
        for (int x = anchor; x > v.width()*8/100 && start-x <= v.scale(4); x--) {
            if (border(rgb(v,x,top))) start = x;
        }
        for (int x = anchor; x < v.width()/3 && x-end <= v.scale(7); x++) {
            if (border(rgb(v,x,top))) end = x;
        }
        if (end-start < v.width()*12/100 || end-start > v.width()*20/100) return false;
        // Follow small translations of the whole bar, keeping the measured width fixed.
        if (center < 0 || Math.abs(start-origin) > v.scale(10) || Math.abs(end-start-span) > v.scale(5)
                || lastWidth != v.width() || lastHeight != v.height()) {
            span = end-start;
            baseline = pending = -1;
        }
        origin = start;
        center = y;
        return true;
    }

    private int borderHits(BattleViewport v, int row) {
        int hits = 0;
        for (int i = 30; i < 54; i++) {
            if (border(rgb(v,v.width()*i/200,row))) hits++;
        }
        return hits;
    }

    private int measureCore(BattleViewport v, int y, int first, int limit) {
        int area = 0, depth = v.scale(3), rows = 2*depth + 1;
        int track = 0, trailWidth = 0;
        boolean bright = false;
        for (int x = first; x < limit; x++) {
            int orange = 0, pale = 0, white = 0, dark = 0;
            for (int line = y-depth; line <= y+depth; line++) {
                int c = rgb(v,x,line);
                int r = c >> 16, g = c >> 8 & 255, b = c & 255;
                if (r >= 178 && r-g > 80 && g-b > 15) {
                    orange++;
                } else if (r >= 8 && r < 178 && r > g+3 && g < 110 && b < 95) {
                    dark++;
                } else {
                    int low = Math.min(r,Math.min(g,b));
                    int spread = Math.max(r,Math.max(g,b)) - low;
                    if (low >= (trailWidth > 0 ? 90 : 105) && spread <= 36) {
                        pale++;
                        if (low >= 180) white++;
                    } else if (r >= 180 && g >= 125 && b >= 100 && r > g && g >= b) {
                        pale++; // antialiasing between the orange and white columns
                    }
                }
            }
            if (orange * 2 >= rows) {
                if (track > 0 || trailWidth > 0) return -1;
                area += orange;
                continue;
            }
            if (track >= 2) continue; // effects behind the translucent empty track
            if ((orange + pale + dark) * 3 < rows * 2) return -1;
            if (dark * 2 >= rows) {
                track++;
            } else if (pale * 2 >= rows && track == 0) {
                trailWidth++;
                if (white * 2 >= rows) bright = true;
            } else return -1;
        }
        // Only a narrow flash touching both the fill and a verified empty track is a light hit.
        if (bright && (track < 2 || trailWidth > v.scale(10))) return -1;
        whiteTrail = bright;
        return area > 0 ? area : -1;
    }
}
