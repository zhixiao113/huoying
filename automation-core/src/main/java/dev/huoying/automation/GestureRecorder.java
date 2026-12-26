package dev.huoying.automation;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** One recorder per recording, fed in order by a single platform adapter. */
public final class GestureRecorder {
    private final ContentRect source;
    private final List<Gesture.Event> events = new ArrayList<>();
    private long originMs;

    public GestureRecorder(ContentRect source) {
        this.source = Objects.requireNonNull(source);
    }

    /** Supply a monotonic clock shared by all pointer IDs. */
    public void record(long timeMs, int pointerId, Gesture.Action action, int x, int y) {
        if (!source.contains(x, y)) {
            throw new IllegalArgumentException("Touch outside source content");
        }
        if (events.isEmpty()) {
            originMs = timeMs;
        }
        long offset = Math.subtractExact(timeMs, originMs);
        events.add(new Gesture.Event(offset, pointerId, action,
                normalize(x - source.left(), source.width()),
                normalize(y - source.top(), source.height())));
    }

    private static double normalize(int pixel, int size) {
        return size == 1 ? 0.5 : pixel / (double) (size - 1);
    }

    /** Validate all transitions before making this snapshot available for playback. */
    public Gesture finish() {
        return new Gesture(events);
    }
}
