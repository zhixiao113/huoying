package dev.huoying.capture;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FramePerformanceTest {
    @Test void followsAcquisitionsWithoutPacingAndReportsIdleWindows() {
        var perf = new FramePerformance(0);
        long start = 0;
        for (int fps : new int[]{120, 110, 60, 120}) {
            for (int i = 0; i < fps; i++) {
                long at = start + i * 1000L / fps;
                assertTrue(perf.trySubmit(at, false));
                perf.completed(at + 1, 1_500_000, -1);
            }
            var window = perf.snapshot(start += 1000);
            assertEquals(fps, window.acquiredFps());
            assertEquals(fps, window.analyzedFps());
            assertEquals(1.5, window.averageLatencyMs());
        }
        assertEquals(0, perf.snapshot(start + 1000).analyzedFps());
    }

    @Test void busyAndNonIncreasingTimestampsAreCountedSeparately() {
        var perf = new FramePerformance(0);
        assertTrue(perf.trySubmit(10, false));
        assertFalse(perf.trySubmit(10, false));
        assertFalse(perf.trySubmit(9, false));
        assertFalse(perf.trySubmit(18, true));
        perf.completed(22, 12_000_000, -1);
        assertTrue(perf.trySubmit(27, false));
        perf.completed(28, 1_000_000, 17);
        assertEquals(new FramePerformance.Snapshot(5, 2, 1, 2, 6.5, 17), perf.snapshot(1000));
    }
}
