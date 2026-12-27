package dev.huoying.capture;

import dev.huoying.recognition.OfflineRecognitionProfile;

import java.util.Objects;

/**
 * Boundary for a local image recognizer that is configured by the domain
 * recognition profile. Implementations may later add ROI extraction, OCR, or
 * an on-device model without changing the capture adapter contract.
 */
@FunctionalInterface
public interface LocalFrameAnalyzer {
    /**
     * Converts one immutable captured frame into a structured domain result.
     * Implementations must preserve the frame timestamp and requested round in
     * the returned {@link StructuredObservation}.
     */
    StructuredObservation analyze(
            CapturedFrame frame,
            long round,
            OfflineRecognitionProfile profile);

    /** Binds a profile and exposes this local analyzer to the capture adapter. */
    default FrameAnalyzer bind(OfflineRecognitionProfile profile) {
        Objects.requireNonNull(profile, "profile");
        return (frame, round) -> analyze(
                Objects.requireNonNull(frame, "frame"), round, profile);
    }
}
