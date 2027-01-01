package dev.huoying.capture;

import dev.huoying.recognition.NinjaName;
import java.util.regex.Pattern;

/** Geometry of the complete span before the nickname, measured independently of OCR. */
public record FighterLabel(boolean version, int width, int height) {
    private static final Pattern NAME = Pattern.compile("[一-鿿·0-9A-Za-z]+(\\[[一-鿿·0-9A-Za-z]+\\])?");

    public record Span(int start, FighterLabel label) {}

    /** Locate the name before the nickname on a dark-on-white grayscale band. */
    public static Span locate(int[] ink, int w, int h, boolean enemyLeft) {
        if (h < 8 || w < h || (long) w*h != ink.length) return null;
        int[] columns = new int[w];
        int threshold = Math.max(1,h/20);
        // Glare along the top can join the final character to the closing bracket.
        // Ignore that margin only for segmentation, preserving tips and OCR pixels.
        for (int y = h/8; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if ((ink[y*w+x] & 255) <= 100) columns[x]++;
            }
        }
        int first = -1, last = -1;
        // Scan from the portrait. Ignore the portrait's rim outside the label.
        for (int i = h/3; i < w; i++) {
            int x = enemyLeft ? i : w-1-i;
            if (columns[x] >= threshold) {
                if (first < 0) first = i;
                last = i;
            } else if (last >= 0 && i-last > h*3/5) break;
        }
        if (first < 0 || first > h*2 || last-first < h || last >= w-2) return null;
        int start = enemyLeft ? first : w-1-last;
        int end = enemyLeft ? last+1 : w-first;
        int boundary = -1, marks = 0;
        for (int x = start; x < end;) {
            if (columns[x] < threshold) { x++; continue; }
            int from = x;
            while (x < end && columns[x] >= threshold) x++;
            if (!opening(ink, w, h, from, x)) {
                if (boundary < 0 && x-from >= 3 && x-from <= h/4) {
                    int high = 0;
                    for (int k = from; k < x; k++) high = Math.max(high, columns[k]);
                    if (high > h*0.61) marks++;
                }
                continue;
            }
            if (boundary >= 0) return null;
            boundary = from;
        }
        if (boundary < 0 || marks != 0 && marks != 2) return null;
        if (boundary-start < h || end-boundary < h/2) return null;
        // A sliver of the portrait can precede the first character.
        int next = start;
        while (next < boundary && columns[next] > 0) next++;
        if (next-start < h/4 && next+h/3 < boundary && columns[next+h/3] == 0) {
            while (next < boundary && columns[next] == 0) next++;
            start = next;
        }
        int length = boundary-start;
        if (length < h) return null;
        return new Span(start, new FighterLabel(marks == 2, length, h));
    }

    // Both tips curve right. Square brackets have a broad cap instead.
    private static boolean opening(int[] ink, int w, int h, int from, int end) {
        if (end-from < 3 || end-from > h/4) return false;
        int top = h, bottom = -1, max = 0;
        int[] centers = new int[h], counts = new int[h];
        for (int y = 0; y < h; y++) {
            for (int x = from; x < end; x++) {
                if ((ink[y*w+x] & 255) <= 100) {
                    counts[y]++;
                    centers[y] += 10*(x-from);
                }
            }
            if (counts[y] == 0) continue;
            centers[y] /= counts[y];
            max = Math.max(max, counts[y]);
            top = Math.min(y,top);
            bottom = y;
        }
        if (bottom-top < h*0.56) return false;
        int mid = (bottom+top)/2;
        for (int y = top; y <= bottom; y++) if (counts[y] == 0) return false;
        return max <= counts[mid]+Math.max(1,h/20)
                && centers[top+1]-centers[mid] >= h/5 && centers[bottom-1]-centers[mid] >= h/5;
    }

    // The compact battle label has four full-width cells on each side of
    // the opening bracket. Only a unique, complete template can identify it.
    public NinjaName matchFullLabel(java.util.Set<NinjaName> names,
                                    java.util.function.BiPredicate<String,String> matches) {
        if (!version || height < 24 || Math.abs(width / (height * 0.85) - 8.64) > 0.20) return null;
        NinjaName found = null;
        for (NinjaName name : names) {
            String key = name.key();
            if (!key.matches("[一-鿿]{4}\\[[一-鿿]{4}\\]")) continue;
            if (!matches.test(key.substring(0,4), key.substring(5,9))) continue;
            if (found != null) return null;
            found = name;
        }
        return found;
    }

    public NinjaName consensus(String[] lines) {
        if (lines.length != 3) return null;
        NinjaName first = parse(lines[0]), second = parse(lines[1]), third = parse(lines[2]);
        if (first != null && (first.equals(second) || first.equals(third))) return first;
        return second != null && second.equals(third) ? second : null;
    }

    /** A flame can hide part of the base name. Require a unique full version,
     * the original label width, two agreeing readings and separate glyph evidence. */
    public NinjaName obstructed(String[] rows, java.util.Set<NinjaName> names,
                                java.util.function.Predicate<String> matchesBase) {
        if (!version || rows.length != 3) return null;
        NinjaName candidate = null;
        for (NinjaName name : names) {
            String key = name.key();
            int split = key.indexOf('[');
            if (split < 4 || key.length()-split < 6 || parse(key) == null) continue;
            String base = key.substring(0,split);
            String end = key.substring(split+1,key.length()-1);
            int votes = 0;
            for (String row : rows) {
                if (row == null) continue;
                String line = row.replace(" ","").replace("　","")
                        .replace('［','[').replace('【','[').replace('(','[')
                        .replace('］',']').replace('】',']').replace(')',']');
                if (line.endsWith("]")) line = line.substring(0,line.length()-1);
                if (!line.endsWith("["+end)) continue;
                String prefix = line.substring(0,line.length()-end.length()-1);
                if (prefix.length() == split-1 && prefix.endsWith(base.substring(split-1))
                        && prefix.matches("[一-鿿]+")) votes++;
            }
            if (votes < 2) continue;
            if (candidate != null) return null;
            candidate = name;
        }
        if (candidate == null) return null;
        String full = candidate.key();
        return matchesBase.test(full.substring(0,full.indexOf('['))) ? candidate : null;
    }

    private NinjaName parse(String line) {
        if (line == null || height <= 0) return null;
        String text = line.replace(" ", "").replace("　", "").replace('［','[').replace('］',']');
        if (version) {
            text = text.replace('【','[').replace('】',']').replace('(', '[').replace(')', ']');
        }
        if (version != text.contains("[") || !NAME.matcher(text).matches()) return null;
        // Square brackets together occupy roughly two thirds of a full character.
        double expected = text.length() - (version ? 1.36 : 0);
        if (Math.abs(width / (height * 0.85) - expected) > 0.5) return null;
        return new NinjaName(text);
    }
}
