package dev.huoying.capture;

/** Per-battle counters. The one-second window is diagnostic only and never paces acquisition. */
public final class FramePerformance {
    public record Snapshot(double acquiredFps, double analyzedFps, long busySkips,
                           long timestampSkips, double averageLatencyMs, long lastConfirmationMs) {}

    private long windowStart;
    private long acquired, analyzed, busySkips, timestampSkips, latencyNs, totalAnalyzed;
    private long lastSubmittedMs = -1;
    private long lastConfirmationMs = -1;
    private double acquiredFps, analyzedFps;

    public FramePerformance(long nowMs) {
        windowStart = nowMs;
    }

    /** Called once per newly acquired battle image, before handing it to the single worker. */
    public synchronized boolean trySubmit(long nowMs, boolean busy) {
        advance(nowMs);
        acquired++;
        if (nowMs <= lastSubmittedMs) {
            timestampSkips++;
            return false;
        }
        if (busy) {
            busySkips++;
            return false;
        }
        lastSubmittedMs = nowMs;
        return true;
    }

    public synchronized void completed(long nowMs, long elapsedNs, long confirmationMs) {
        advance(nowMs);
        analyzed++;
        totalAnalyzed++;
        latencyNs += elapsedNs;
        if (confirmationMs >= 0) lastConfirmationMs = confirmationMs;
    }

    public synchronized Snapshot snapshot(long nowMs) {
        advance(nowMs);
        return new Snapshot(acquiredFps, analyzedFps, busySkips, timestampSkips,
                totalAnalyzed == 0 ? 0 : latencyNs / 1_000_000.0 / totalAnalyzed, lastConfirmationMs);
    }

    private void advance(long nowMs) {
        long span = nowMs - windowStart;
        if (span < 1_000) return;
        acquiredFps = span >= 2_000 ? 0 : acquired * 1_000.0 / span;
        analyzedFps = span >= 2_000 ? 0 : analyzed * 1_000.0 / span;
        windowStart = nowMs;
        acquired = analyzed = 0;
    }
}
