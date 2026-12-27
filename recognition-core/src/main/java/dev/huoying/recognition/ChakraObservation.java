package dev.huoying.recognition;

/** One offline estimate of the opponent's visible chakra-bar fill ratio. */
public record ChakraObservation(long round, long capturedAtMs, double fillRatio, double confidence) {
    public ChakraObservation {
        if (round < 1) throw new IllegalArgumentException("round must be positive");
        if (capturedAtMs < 0) throw new IllegalArgumentException("capturedAtMs must be non-negative");
        validate(fillRatio, "fillRatio");
        validate(confidence, "confidence");
    }

    private static void validate(double value, String name) {
        if (!Double.isFinite(value) || value < 0 || value > 1) {
            throw new IllegalArgumentException(name + " must be in [0, 1]");
        }
    }
}
