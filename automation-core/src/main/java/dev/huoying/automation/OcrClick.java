package dev.huoying.automation;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Convert a unique, high-confidence text match into a previewable tap. */
public final class OcrClick {
    private static final long TAP_MS = 60;

    private OcrClick() {}

    public record Match(String text, double confidence, ContentRect bounds) {
        public Match {
            Objects.requireNonNull(text);
            Objects.requireNonNull(bounds);
            if (!(confidence >= 0 && confidence <= 1)) {
                throw new IllegalArgumentException("Confidence must be in [0, 1]");
            }
        }
    }

    public static Optional<Gesture> plan(String text, double minConfidence, ContentRect content,
                                         List<Match> matches) {
        Objects.requireNonNull(content);
        String expected = text.strip();
        if (expected.isEmpty() || !(minConfidence > 0 && minConfidence <= 1)) {
            throw new IllegalArgumentException("Provide a target and a confidence threshold in (0, 1]");
        }

        ContentRect candidate = null;
        for (var match : matches) {
            if (match.confidence() < minConfidence || !expected.equals(match.text().strip())) {
                continue;
            }
            if (candidate != null || !content.contains(match.bounds())) {
                return Optional.empty();
            }
            candidate = match.bounds();
        }
        if (candidate == null) {
            return Optional.empty();
        }

        int x = candidate.left() + candidate.width() / 2;
        int y = candidate.top() + candidate.height() / 2;
        var tap = new GestureRecorder(content);
        tap.record(0, 0, Gesture.Action.DOWN, x, y);
        tap.record(TAP_MS, 0, Gesture.Action.UP, x, y);
        return Optional.of(tap.finish());
    }
}
