package dev.huoying.capture;

import java.util.Objects;

/**
 * An immutable frame copied from an Android ImageReader or another local source.
 * The byte array is cloned on construction and access so a producer cannot mutate
 * a frame while the recognizer is using it.
 */
public record CapturedFrame(
        long capturedAtMs,
        int width,
        int height,
        PixelFormat pixelFormat,
        byte[] data) {

    public CapturedFrame {
        if (capturedAtMs < 0) throw new IllegalArgumentException("capturedAtMs must be non-negative");
        if (width < 1) throw new IllegalArgumentException("width must be positive");
        if (height < 1) throw new IllegalArgumentException("height must be positive");
        pixelFormat = Objects.requireNonNull(pixelFormat, "pixelFormat");
        data = Objects.requireNonNull(data, "data").clone();
        if (data.length == 0) throw new IllegalArgumentException("data must not be empty");
    }

    @Override
    public byte[] data() {
        return data.clone();
    }
}
