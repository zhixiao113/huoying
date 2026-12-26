package dev.huoying.automation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** A complete, immutable touch sequence. Equal timestamps retain insertion order. */
public record Gesture(List<Event> events) {
    public enum Action { DOWN, MOVE, UP }

    public record Event(long offsetMs, int pointerId, Action action, double x, double y) {
        public Event {
            Objects.requireNonNull(action);
            if (offsetMs < 0 || pointerId < 0 || !(x >= 0 && x <= 1 && y >= 0 && y <= 1)) {
                throw new IllegalArgumentException("Invalid time, pointer or normalized coordinate");
            }
        }

        Step project(ContentRect target) {
            return new Step(offsetMs, pointerId, action,
                    target.left() + (int) Math.round(x * (target.width() - 1)),
                    target.top() + (int) Math.round(y * (target.height() - 1)));
        }
    }

    public record Step(long offsetMs, int pointerId, Action action, int x, int y) {}

    public Gesture {
        events = List.copyOf(events);
        if (events.isEmpty() || events.get(0).offsetMs() != 0) {
            throw new IllegalArgumentException("Gesture must begin at offset zero");
        }

        var active = new HashSet<Integer>();
        long previousMs = 0;
        for (var event : events) {
            if (event.offsetMs() < previousMs) {
                throw new IllegalArgumentException("Out-of-order timestamp");
            }
            previousMs = event.offsetMs();
            boolean valid = switch (event.action()) {
                case DOWN -> active.add(event.pointerId());
                case MOVE -> active.contains(event.pointerId());
                case UP -> active.remove(event.pointerId());
            };
            if (!valid) {
                throw new IllegalArgumentException("Invalid pointer transition: " + event);
            }
        }
        if (!active.isEmpty()) {
            throw new IllegalArgumentException("Gesture ends with active pointers");
        }
    }

    public List<Step> mapTo(ContentRect target) {
        var steps = new ArrayList<Step>(events.size());
        for (var event : events) {
            steps.add(event.project(target));
        }
        return List.copyOf(steps);
    }
}
