package dev.huoying.recognition;

import java.util.Objects;

/**
 * A result produced for one captured screen frame by an offline recognizer.
 * The recognizer may be OCR, a template matcher, or an on-device model.
 */
public record FrameObservation(
        long round,
        long capturedAtMs,
        String opponentName,
        double opponentConfidence,
        double substitutionConfidence) {

    public FrameObservation {
        if (round < 1) throw new IllegalArgumentException("round must be positive");
        if (capturedAtMs < 0) throw new IllegalArgumentException("capturedAtMs must be non-negative");
        opponentName = Objects.requireNonNull(opponentName, "opponentName").strip();
        validateConfidence(opponentConfidence, "opponentConfidence");
        validateConfidence(substitutionConfidence, "substitutionConfidence");
    }

    private static void validateConfidence(double value, String name) {
        if (!Double.isFinite(value) || value < 0 || value > 1) {
            throw new IllegalArgumentException(name + " must be in [0, 1]");
        }
    }
}
