package dev.huoying.capture;

import dev.huoying.recognition.NinjaName;
import java.util.regex.Pattern;

/** Geometry of the complete span before the nickname, measured independently of OCR. */
public record FighterLabel(boolean version, int width, int height) {
    private static final Pattern NAME = Pattern.compile("[一-鿿·0-9A-Za-z]+(\\[[一-鿿·0-9A-Za-z]+\\])?");

    public NinjaName consensus(String[] lines) {
        if (lines.length != 3) return null;
        NinjaName first = parse(lines[0]), second = parse(lines[1]), third = parse(lines[2]);
        if (first != null && (first.equals(second) || first.equals(third))) return first;
        return second != null && second.equals(third) ? second : null;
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
