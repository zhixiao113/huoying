package dev.huoying.recognition;

/** Rules for filtering visible chakra-bar changes. */
public record ChakraRule(double minConfidence, double minDrop, long maxSampleGapMs) {
    public ChakraRule {
        validate(minConfidence, "minConfidence");
        validate(minDrop, "minDrop");
        if (minDrop <= 0) throw new IllegalArgumentException("minDrop must be positive");
        if (maxSampleGapMs < 0) throw new IllegalArgumentException("maxSampleGapMs must be non-negative");
    }

    private static void validate(double value, String name) {
        if (!Double.isFinite(value) || value < 0 || value > 1) {
            throw new IllegalArgumentException(name + " must be in [0, 1]");
        }
    }

    public static ChakraRule initial() {
        // Deliberately conservative until device footage is labeled.
        return new ChakraRule(0.85, 0.04, 500);
    }
}
