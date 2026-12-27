package dev.huoying.recognition;

/** Tuning values for a local recognizer. All time values use milliseconds. */
public record OfflineRecognitionProfile(
        double minOpponentConfidence,
        double minSubstitutionConfidence,
        int consecutiveFrames,
        long maxFrameGapMs) {

    public OfflineRecognitionProfile {
        validateConfidence(minOpponentConfidence, "minOpponentConfidence");
        validateConfidence(minSubstitutionConfidence, "minSubstitutionConfidence");
        if (consecutiveFrames < 1) throw new IllegalArgumentException("consecutiveFrames must be positive");
        if (maxFrameGapMs < 0) throw new IllegalArgumentException("maxFrameGapMs must be non-negative");
    }

    public static OfflineRecognitionProfile initial() {
        // Conservative defaults for replay calibration, not an accuracy claim.
        return new OfflineRecognitionProfile(0.90, 0.90, 2, 250);
    }

    private static void validateConfidence(double value, String name) {
        if (!Double.isFinite(value) || value < 0 || value > 1) {
            throw new IllegalArgumentException(name + " must be in [0, 1]");
        }
    }
}
