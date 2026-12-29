package dev.huoying.capture;

/** One reminder per cooldown, even when frame delivery pauses. Owned by the UI thread. */
public final class CooldownReminder {
    public static final int DEFAULT_SECONDS = 1;
    public static final int MAX_SECONDS = CandidateCaptureSession.COOLDOWN_MS / 1_000;
    private final int leadMs;
    private long notifiedDeadline;

    public CooldownReminder() {
        this(DEFAULT_SECONDS);
    }

    public CooldownReminder(int remainingSeconds) {
        if (remainingSeconds < 0 || remainingSeconds > MAX_SECONDS) {
            throw new IllegalArgumentException("Invalid reminder time");
        }
        leadMs = remainingSeconds * 1_000;
    }

    public boolean due(long deadlineMs, long nowMs) {
        if (deadlineMs <= 0 || deadlineMs == notifiedDeadline) return false;
        long remaining = deadlineMs - nowMs;
        // The UI tick can land just after zero. Never replay an old completion.
        if (remaining > leadMs || remaining <= (leadMs == 0 ? -1_000 : 0)) return false;
        notifiedDeadline = deadlineMs;
        return true;
    }

    public long nextCheckDelayMs(long remainingMs) {
        long untilReminder = remainingMs - leadMs;
        return untilReminder > 0 ? Math.min(100, untilReminder) : 100;
    }
}
