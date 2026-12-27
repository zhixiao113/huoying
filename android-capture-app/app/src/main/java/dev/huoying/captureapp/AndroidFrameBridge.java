package dev.huoying.captureapp;

import android.media.Image;

import dev.huoying.capture.CapturedFrame;
import dev.huoying.capture.FrameAnalyzer;
import dev.huoying.capture.MediaProjectionCaptureAdapter;
import dev.huoying.capture.ObservationSink;
import dev.huoying.capture.PixelFormat;
import dev.huoying.capture.ProjectionHandle;
import dev.huoying.capture.RgbaFrameCopier;

import java.util.Objects;

/** Converts sampled Android images into the platform-neutral capture boundary. */
final class AndroidFrameBridge implements AutoCloseable {
    private final MediaProjectionCaptureAdapter adapter;
    private final int targetWidth;
    private final int targetHeight;

    AndroidFrameBridge(int width, int height, int targetWidth, int targetHeight,
                       FrameAnalyzer analyzer, ObservationSink sink) {
        this.targetWidth = targetWidth;
        this.targetHeight = targetHeight;
        adapter = new MediaProjectionCaptureAdapter(
                Objects.requireNonNull(analyzer, "analyzer"),
                Objects.requireNonNull(sink, "sink"));
        adapter.start(new ProjectionHandle("android-media-projection", targetWidth, targetHeight), 1);
    }

    void submit(Image image) {
        Objects.requireNonNull(image, "image");
        if (image.getFormat() != android.graphics.PixelFormat.RGBA_8888) {
            throw new IllegalArgumentException("Image format must be RGBA_8888");
        }
        Image.Plane plane = image.getPlanes()[0];
        byte[] pixels = RgbaFrameCopier.copyScaled(
                plane.getBuffer(), image.getWidth(), image.getHeight(),
                plane.getRowStride(), plane.getPixelStride(), targetWidth, targetHeight);
        adapter.submit(new CapturedFrame(
                image.getTimestamp() / 1_000_000L,
                targetWidth, targetHeight, PixelFormat.RGBA_8888, pixels));
    }

    @Override
    public void close() {
        adapter.stop();
    }
}
