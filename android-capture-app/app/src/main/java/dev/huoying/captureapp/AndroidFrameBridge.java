package dev.huoying.captureapp;

import android.media.Image;

import dev.huoying.capture.CandidateCaptureSession;

/** Borrows each plane synchronously. The service owns the image and closes it after submit. */
final class AndroidFrameBridge {
    private final CandidateCaptureSession session;
    private final int width;
    private final int height;

    AndroidFrameBridge(int width, int height, CandidateCaptureSession.PlayerSide playerSide) {
        this.width = width;
        this.height = height;
        session = new CandidateCaptureSession(width, height, android.os.SystemClock::elapsedRealtime, playerSide);
    }

    CandidateCaptureSession.Stats submit(Image image, long capturedAtMs) {
        if (image.getFormat() != android.graphics.PixelFormat.RGBA_8888
                || image.getWidth() != width || image.getHeight() != height) {
            throw new IllegalArgumentException("Unexpected projection image format or size");
        }
        Image.Plane plane = image.getPlanes()[0];
        return session.submit(plane.getBuffer(), plane.getRowStride(), plane.getPixelStride(), capturedAtMs);
    }
}
