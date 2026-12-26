package dev.huoying.automation;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Walk a virtual timeline without sleeping or injecting device input. */
public final class DryRun {
    private DryRun() {}

    /** Returns the number of steps delivered. Cancellation is checked before every step. */
    public static int play(Gesture gesture, ContentRect target, BooleanSupplier cancelled,
                           Consumer<Gesture.Step> preview) {
        Objects.requireNonNull(target);
        Objects.requireNonNull(cancelled);
        Objects.requireNonNull(preview);
        int sent = 0;
        for (var event : gesture.events()) {
            if (cancelled.getAsBoolean()) {
                break;
            }
            preview.accept(event.project(target));
            sent++;
        }
        return sent;
    }
}
