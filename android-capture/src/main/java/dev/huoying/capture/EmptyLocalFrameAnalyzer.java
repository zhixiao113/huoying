package dev.huoying.capture;

import dev.huoying.recognition.FrameObservation;
import dev.huoying.recognition.OfflineRecognitionProfile;

import java.util.Objects;

/**
 * Safe placeholder for devices where the local recognizer is not installed.
 * It consumes the frame boundary and emits an explicit low-confidence result,
 * so callers never mistake a missing recognizer for a positive detection.
 */
public final class EmptyLocalFrameAnalyzer implements LocalFrameAnalyzer {
    @Override
    public StructuredObservation analyze(
            CapturedFrame frame,
            long round,
            OfflineRecognitionProfile profile) {
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(profile, "profile");
        if (round < 1) throw new IllegalArgumentException("round must be positive");
        return new StructuredObservation(
                new FrameObservation(round, frame.capturedAtMs(), "", 0, 0),
                null);
    }
}
