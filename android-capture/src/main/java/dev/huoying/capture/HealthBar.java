package dev.huoying.capture;

import dev.huoying.recognition.BattleEvidence;
import dev.huoying.recognition.BattleEvidence.Health;

/** Track the end of the orange core, in native pixels. */
final class HealthBar {
    private final boolean left;
    private int baseline = -1, pending = -1;
    private long lastAt;
    private int lastWidth, lastHeight;
    private int center = -1;
    private int origin;
    private int span;
    private boolean whiteTrail;
    private boolean duelLayout;

    HealthBar(boolean left) { this.left = left; }

    int center() { return center; }
    int origin() { return origin; }
    boolean whiteTrail() { return whiteTrail; }

    void reset() {
        center = baseline = pending = -1;
        whiteTrail = false;
    }

    BattleEvidence read(BattleViewport view, int seconds, long now) {
        boolean previousTrail = whiteTrail;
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
        boolean heavyHit = false;
        if (baseline >= 0) {
            // Only the sloping cap requires two columns. On the flat track keep
            // one-column hits, but don't raise the baseline for a one-pixel shimmer.
            boolean trail = whiteTrail || previousTrail;
            int tipStart = (span - view.scale(12) - view.scale(5)) * rows;
            int minLoss = duelLayout && baseline > tipStart ? 2 * rows : rows;
            if (baseline - area >= minLoss && baseline - pending >= minLoss && pending >= 0) {
                heavyHit = duelLayout && trail
                        && baseline - Math.max(area, pending) >= rows * view.scale(14);
                state = Health.DECREASED;
                baseline = area;
            } else if (Math.abs(baseline - area) < minLoss || duelLayout && area == baseline + rows) {
                state = Health.STABLE;
            } else if (area > baseline && pending > baseline + (duelLayout ? rows : 0)) {
                baseline = area;
            }
        } else if (pending >= 0 && Math.abs(area-pending) < rows) {
            baseline = area;
            state = Health.STABLE;
        }
        pending = area;
        return new BattleEvidence(seconds, area, state, heavyHit);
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
        for (int x = anchor; x > v.width()*8/100 && start-x <= v.scale(16); x--) {
            if (border(rgb(v,x,top))) start = x;
        }
        for (int x = anchor; x < v.width()/3 && x-end <= v.scale(7); x++) {
            if (border(rgb(v,x,top))) end = x;
        }
        // On a 16:9 duel HUD the blue flames cover the outer stroke. Once
        // both borders are confirmed, measure from a fixed portrait inset so
        // the moving flames cannot change the apparent length of the bar.
        duelLayout = BattleViewport.standardAspect(v.width(), v.height())
                && Math.abs(y-v.scale(102)) <= v.scale(5);
        if (duelLayout) {
            start = v.width()*11/100;
            end = v.width()*29/100;
        }
        if (end-start < v.width()*12/100 || end-start > v.width()*20/100) return false;
        // Chakra flames interrupt the portrait end. Keep a fixed ruler while the
        // inner cap stays put, so a flickering border cannot look like damage.
        if (center < 0 || Math.abs(end - (origin + span)) > v.scale(4)
                || Math.abs(center - y) > v.scale(10)
                || lastWidth != v.width() || lastHeight != v.height()) {
            origin = start;
            span = end-start;
            baseline = pending = -1;
        }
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
        int depth = v.scale(3), rows = 2*depth + 1;
        int edge = -1;
        for (int x = first; x < limit; x++) {
            int orange = 0;
            for (int line = y-depth; line <= y+depth; line++) {
                int c = rgb(v,x,line);
                int r = c >> 16, g = c >> 8 & 255, b = c & 255;
                if (r >= 178 && r-g > 80 && g-b > 15) orange++;
            }
            if (orange * 2 < rows) continue;
            // A white flash may cover the portrait-end flame. Only ignore it
            // inside the portrait margin, never across the main health track.
            boolean portrait = duelLayout && x <= v.width()*13/100;
            if (!portrait && edge >= 0 && edge != x && (x > first + v.scale(130)
                    || x-edge > v.scale(32) || !flameBelow(v, y, edge, x))) return -1;
            edge = x+1;
        }
        if (edge <= first || !checkTrack(v, y, edge, limit, depth)) return -1;
        if (duelLayout && edge >= limit - v.scale(3)) {
            // Near full health the first damage can be confined to the upper
            // tip of the sloping cap. Require two orange pixels per column.
            int tip = edge;
            for (int x = edge; x < limit + v.scale(9); x++) {
                int orange = 0;
                for (int line = y-v.scale(9); line <= y-v.scale(4); line++) {
                    int c = rgb(v,x,line);
                    int r = c >> 16, g = c >> 8 & 255;
                    if (r >= 132 && r-g > 60) orange++;
                }
                if (orange < 2) break;
                tip++;
            }
            edge = tip;
        }
        return (edge-first)*rows;
    }

    // A blue flame rising out of a diamond can split the orange fill. It must
    // also cross the lower border, unlike a flash or gap inside the bar.
    private boolean flameBelow(BattleViewport v, int y, int start, int end) {
        // A flickering flame can split into two streaks just above the border.
        int margin = duelLayout ? v.scale(4) : 0;
        for (int x = start - margin; x < end + margin; x++) {
            int c = rgb(v, x, y + v.scale(9));
            int r = c >> 16, g = c >> 8 & 255, b = c & 255;
            if (b >= 100 && b > r+15 && b > g) return true;
        }
        return false;
    }

    private boolean checkTrack(BattleViewport v, int y, int edge, int limit, int depth) {
        whiteTrail = false;
        if (edge == limit) return true;
        int rows = 2*depth + 1;
        int track = 0, trailWidth = 0;
        boolean bright = false;
        // Near full health the visible empty track extends into the sloping cap.
        for (int x = edge; x < limit + v.scale(8); x++) {
            int pale = 0, white = 0, dark = 0;
            for (int line = y-depth; line <= y+depth; line++) {
                int c = rgb(v,x,line);
                int r = c >> 16, g = c >> 8 & 255, b = c & 255;
                int low = Math.min(r,Math.min(g,b));
                int spread = Math.max(r,Math.max(g,b)) - low;
                if (low >= 180 && spread <= 55) white++;
                if (r >= 24 && r < 185 && g < 155 && b < 155) {
                    dark++;
                } else if (low >= 90 && spread <= 60 || r >= 180 && g >= 125 && b >= 95
                        || duelLayout && r >= 180 && g >= 100 && b >= 65) {
                    pale++;
                }
            }
            if (dark * 2 >= rows) {
                if (++track >= 2) {
                    whiteTrail = bright;
                    return true;
                }
            } else if (track == 0 && (pale * 2 >= rows
                    || duelLayout && pale + dark >= rows-1 && pale > 0)) {
                if (++trailWidth > v.scale(duelLayout ? 32 : 10)) return false;
                if (white * 2 >= rows) bright = true;
            } else return false;
        }
        return false;
    }
}
