package dev.huoying.recognition;

import java.util.Optional;

/** Only construct directly when the entire name and its boundary are known. */
public record NinjaName(String key) {
    public NinjaName {
        key = normalize(key);
        if (key.isEmpty()) throw new IllegalArgumentException("empty ninja name");
    }

    private static String normalize(String text) {
        return text.strip().replace('［', '[').replace('］', ']');
    }

    /** A complete battle label ends with a nickname. Never guess from a bare prefix. */
    public static Optional<NinjaName> fromBattleLine(String line) {
        if (line == null) return Optional.empty();
        String text = line.strip();
        if (!text.endsWith(")") && !text.endsWith("）")) return Optional.empty();
        int open = Math.max(text.lastIndexOf('('), text.lastIndexOf('（'));
        if (open <= 0) return Optional.empty();
        if ((text.charAt(open) == '(') != text.endsWith(")")) return Optional.empty();
        String name = normalize(text.substring(0, open));
        String nickname = text.substring(open + 1, text.length() - 1);
        if (name.isEmpty() || name.endsWith("…") || name.endsWith("...")
                || nickname.indexOf(')') >= 0 || nickname.indexOf('）') >= 0
                || !balanced(name, '(', ')') || !balanced(name, '（', '）')
                || !balanced(name, '[', ']')) {
            return Optional.empty();
        }
        return Optional.of(new NinjaName(name));
    }

    private static boolean balanced(String name, char open, char close) {
        int depth = 0;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == open) depth++;
            if (c == close) depth--;
            if (depth < 0) return false;
        }
        return depth == 0;
    }
}
