package dev.huoying.automation;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static dev.huoying.automation.Gesture.Action.DOWN;
import static dev.huoying.automation.Gesture.Action.MOVE;
import static dev.huoying.automation.Gesture.Action.UP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GestureTest {
    private final ContentRect source = new ContentRect(60, 20, 201, 101);

    @Test
    void preservesSimultaneousPointersAndOffsetsAcrossDifferentContentBounds() {
        var recorder = new GestureRecorder(source);
        recorder.record(500, 7, DOWN, 60, 20);
        recorder.record(500, 2, DOWN, 260, 120);
        recorder.record(550, 7, MOVE, 160, 45);
        recorder.record(630, 2, UP, 260, 120);
        recorder.record(660, 7, UP, 160, 45);
        var steps = recorder.finish().mapTo(new ContentRect(-800, 10, 801, 201));
        assertEquals(List.of(
                new Gesture.Step(0, 7, DOWN, -800, 10),
                new Gesture.Step(0, 2, DOWN, 0, 210),
                new Gesture.Step(50, 7, MOVE, -400, 60),
                new Gesture.Step(130, 2, UP, 0, 210),
                new Gesture.Step(160, 7, UP, -400, 60)), steps);
    }

    @Test
    void validatesTransitionsAndTimestampsEvenForImportedGestures() {
        var down = event(0, 0, DOWN);
        var up = event(9, 0, UP);
        rejects();
        rejects(event(1, 0, DOWN), up);
        rejects(down, event(10, 0, MOVE), up);
        rejects(down, down, up);
        rejects(event(0, 0, UP));
        rejects(down, event(1, 1, MOVE), up);
        rejects(down, event(1, 1, DOWN), up);
        rejects(down, up, up);
        assertThrows(IllegalArgumentException.class, () -> event(0, -1, DOWN));
        assertThrows(IllegalArgumentException.class, () -> new Gesture.Event(0, 0, DOWN, Double.NaN, 1));
        assertThrows(IllegalArgumentException.class, () -> new Gesture.Event(0, 0, DOWN, 0, 1.1));
    }

    @Test
    void rejectsTouchOutsideContentAndHandlesOnePixelAxis() {
        assertThrows(IllegalArgumentException.class, () -> new ContentRect(Integer.MAX_VALUE, 0, 2, 1));
        var recorder = new GestureRecorder(new ContentRect(4, 5, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> recorder.record(9, 0, DOWN, 5, 5));
        recorder.record(10, 0, DOWN, 4, 5);
        assertThrows(IllegalArgumentException.class, recorder::finish);
        recorder.record(25, 0, UP, 4, 5);
        assertEquals(new Gesture.Step(0, 0, DOWN, 160, 70), recorder.finish().mapTo(source).get(0));
    }

    @Test
    void immutableSnapshotSurvivesLaterRecordingAndReusingTheSamePointer() {
        var recorder = new GestureRecorder(source);
        recorder.record(91, 0, DOWN, 80, 30);
        recorder.record(94, 0, UP, 80, 30);
        var first = recorder.finish();
        recorder.record(100, 0, DOWN, 96, 30);
        recorder.record(104, 0, UP, 96, 30);
        assertEquals(2, first.events().size());
        assertEquals(4, recorder.finish().events().size());
        assertThrows(UnsupportedOperationException.class, first.events()::clear);
    }

    @Test
    void previewCanStopBeforeFirstOrBetweenSteps() {
        var gesture = new Gesture(List.of(event(0, 1, DOWN), event(500, 1, MOVE), event(700, 1, UP)));
        var preview = new ArrayList<Gesture.Step>();
        assertEquals(0, DryRun.play(gesture, source, () -> true, preview::add));
        assertEquals(2, DryRun.play(gesture, source, () -> preview.size() >= 2, preview::add));
        assertEquals(gesture.mapTo(source).subList(0, 2), preview);
    }

    private static Gesture.Event event(long offset, int pointer, Gesture.Action action) {
        return new Gesture.Event(offset, pointer, action, 0.5, 0.5);
    }

    private static void rejects(Gesture.Event... events) {
        assertThrows(IllegalArgumentException.class, () -> new Gesture(List.of(events)));
    }
}
