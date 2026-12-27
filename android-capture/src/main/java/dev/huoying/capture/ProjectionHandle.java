package dev.huoying.capture;

import java.util.Objects;

/**
 * Opaque handle created after the user grants MediaProjection permission.
 * Android code owns the actual MediaProjection object and supplies only this
 * validated boundary handle to the platform-neutral adapter.
 */
public record ProjectionHandle(String id, int width, int height) {
    public ProjectionHandle {
        id = Objects.requireNonNull(id, "id").strip();
        if (id.isEmpty()) throw new IllegalArgumentException("id must not be blank");
        if (width < 1) throw new IllegalArgumentException("width must be positive");
        if (height < 1) throw new IllegalArgumentException("height must be positive");
    }
}
