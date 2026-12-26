package dev.huoying.automation;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OcrClickTest {
    private final ContentRect area = new ContentRect(120, 60, 600, 300);
    private final ContentRect inside = new ContentRect(131, 70, 50, 18);
    private final OcrClick.Match target = new OcrClick.Match(" 确认 ", 0.9, inside);

    @Test
    void plansAtCenterOfTheOnlyQualifiedExactMatch() {
        var matches = List.of(new OcrClick.Match("确认删除", 0.99, inside),
                new OcrClick.Match("确认", 0.89, inside), target);
        var gesture = OcrClick.plan("确认", 0.9, area, matches).orElseThrow();
        assertEquals(List.of(
                new Gesture.Step(0, 0, Gesture.Action.DOWN, 156, 79),
                new Gesture.Step(60, 0, Gesture.Action.UP, 156, 79)), gesture.mapTo(area));
    }

    @Test
    void refusesAmbiguousLowScorePartialTextAndOutOfBoundsMatches() {
        var second = new OcrClick.Match("确认", 0.99, new ContentRect(190, 70, 50, 18));
        assertTrue(OcrClick.plan("确认", 0.9, area, List.of(target, second)).isEmpty());
        assertTrue(OcrClick.plan("确认", 0.91, area, List.of(target)).isEmpty());
        assertTrue(OcrClick.plan("确", 0.9, area, List.of(target)).isEmpty());
        var clipped = new OcrClick.Match("确认", 1, new ContentRect(700, 60, 21, 10));
        assertTrue(OcrClick.plan("确认", 0.9, area, List.of(clipped)).isEmpty());
    }

    @Test
    void invalidScoresAndBlankTargetsCannotBypassValidation() {
        assertThrows(IllegalArgumentException.class, () -> new OcrClick.Match("确认", Double.NaN, inside));
        assertThrows(IllegalArgumentException.class, () -> OcrClick.plan("确认", Double.NaN, area, List.of(target)));
        assertThrows(IllegalArgumentException.class, () -> OcrClick.plan(" ", 0.9, area, List.of(target)));
    }
}
