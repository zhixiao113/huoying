package dev.huoying.captureapp;

import android.media.Image;
import android.content.res.AssetManager;

import dev.huoying.capture.CandidateCaptureSession;
import dev.huoying.capture.MatchLineup;

/** Borrows each plane synchronously. The service owns the image and closes it after submit. */
final class AndroidFrameBridge implements AutoCloseable {
    private FighterOcr ocr;
    private final AssetManager assets;
    private final CandidateCaptureSession.PlayerSide playerSide;
    private int position = -1;

    @Override public void close() { ocr.close(); }

    private CandidateCaptureSession session;
    private final int width;
    private final int height;

    AndroidFrameBridge(AssetManager assets, int width, int height, CandidateCaptureSession.PlayerSide playerSide) {
        this.assets = assets;
        ocr = new FighterOcr(assets);
        this.width = width;
        this.height = height;
        this.playerSide = playerSide;
        session = newSession();
    }

    private CandidateCaptureSession newSession() {
        return new CandidateCaptureSession(width, height, android.os.SystemClock::elapsedRealtime,
                playerSide);
    }

    CandidateCaptureSession.Stats submit(Image image, long capturedAtMs, MatchLineup lineup) {
        if (image.getFormat() != android.graphics.PixelFormat.RGBA_8888
                || image.getWidth() != width || image.getHeight() != height) {
            throw new IllegalArgumentException("Unexpected projection image format or size");
        }
        Image.Plane plane = image.getPlanes()[0];
        var buffer = plane.getBuffer();
        int next = lineup.position();
        // Bench crosses can correct the slot even if the large defeat cross was missed.
        if (position >= 0 && position != next) {
            ocr.close();
            ocr = new FighterOcr(assets);
            session = newSession();
        }
        position = next;
        var name = lineup.confirmedEnemy();
        if (name == null) name = ocr.take(capturedAtMs);
        var stats = session.submit(buffer, plane.getRowStride(), plane.getPixelStride(), capturedAtMs, name);
        ocr.scan(stats.round(), stats.nameBand(), buffer, plane.getRowStride(), plane.getPixelStride(), capturedAtMs);
        return stats;
    }
}
