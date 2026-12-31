package dev.huoying.capture;

import dev.huoying.recognition.NinjaCatalog;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** Candidate identities. Position, active catalog and rule selection are checked separately. */
public final class LineupNames {
    public record Match(String raw, String confirmed, int score, boolean visuallyChecked) {
        public Match(String raw, String confirmed, int score) {
            this(raw, confirmed, score, false);
        }
        public String label() {
            return confirmed != null ? confirmed : raw.isEmpty() ? "未读到" : raw;
        }
        public String detail() {
            return (confirmed == null ? label() : raw + " → " + confirmed)
                    + " (" + score + "%)" + (visuallyChecked ? " · 字形复核" : "");
        }
    }

    private record Entry(String name, String base, String version) {}
    private final List<Entry> entries = new ArrayList<>();

    public LineupNames(NinjaCatalog catalog) {
        for (var ninja : catalog.names()) {
            String name = ninja.key();
            int pos = name.indexOf('[');
            String base = pos < 0 ? name : name.substring(0, pos);
            entries.add(new Entry(name, clean(base), pos < 0 ? "" : clean(name.substring(pos))));
        }
    }

    private static String clean(String text) {
        return text.replaceAll("[\\s·•・\\[\\]【】［］]", "");
    }

    // A missing yellow row and a present but unreadable one carry different evidence.
    public Match match(String name, String version, boolean hasVersion) {
        return match(name, version, hasVersion, ignored -> false, ignored -> false);
    }

    public Match match(String name, String version, boolean hasVersion,
                       Predicate<String> baseShape, Predicate<String> versionShape) {
        String raw = name + (hasVersion && !version.isEmpty() ? "[" + version + "]" : "");
        if (entries.isEmpty()) return new Match(raw, null, 0);
        String base = clean(name), variant = clean(version);
        if (base.isEmpty() || (hasVersion ? variant.isEmpty() : !variant.isEmpty())) return new Match(raw, null, 0);
        int best = 0, next = 0;
        String candidate = null;
        boolean checked = false;
        boolean knownBase = entries.stream().anyMatch(e -> base.equals(e.base));
        for (Entry e : entries) {
            if (hasVersion == e.version.isEmpty() || (knownBase && !base.equals(e.base))) continue;
            int nameScore = similarity(base, e.base);
            if (base.length() == e.base.length()+1) {
                // A stray stroke can appear as an extra OCR character. Require a full glyph check.
                for (int i = 0; i < base.length(); i++) {
                    if ((base.substring(0,i)+base.substring(i+1)).equals(e.base)) {
                        nameScore = 100 - Math.round(100f/base.length());
                        break;
                    }
                }
            }
            int variantScore = similarity(variant, e.version);
            // An almost correct surname or a shared version is never enough on its own.
            if (nameScore < 100 && (e.base.length() < 3 || nameScore < 50 || !baseShape.test(e.base))) continue;
            boolean checkVersion = variantScore < 75;
            if (checkVersion && (variantScore < 50 || !versionShape.test(e.version))) continue;
            int score = Math.round((nameScore*base.length()+variantScore*variant.length())
                    / (float)(base.length()+variant.length()));
            if (score > best) {
                next = best;
                best = score;
                candidate = e.name;
                checked = nameScore < 100 || checkVersion;
            } else next = Math.max(next, score);
        }
        boolean unique = best == 100 ? next < 100 : best-next >= 15;
        return new Match(raw, best >= 75 && unique ? candidate : null, best, checked);
    }

    // Scores describe text agreement, not probability. Never complete a truncated label.
    private static int similarity(String a, String b) {
        if (a.equals(b)) return 100;
        if (a.length() != b.length()) return 0;
        int changes = 0;
        for (int i = 0; i < a.length(); i++) if (a.charAt(i) != b.charAt(i)) changes++;
        return changes > 2 ? 0 : 100 - Math.round(100f * changes / a.length());
    }
}
