package dev.huoying.capture;

import dev.huoying.recognition.ChakraObservation;
import dev.huoying.recognition.FrameObservation;

import java.util.Objects;

/**
 * Structured output for one captured frame. The optional chakra observation is
 * null when the visual analyzer cannot read the opponent bar in this frame.
 */
public record StructuredObservation(FrameObservation frame, ChakraObservation chakra) {
    public StructuredObservation {
        frame = Objects.requireNonNull(frame, "frame");
        if (chakra != null) {
            if (chakra.round() != frame.round()) {
                throw new IllegalArgumentException("chakra round must match frame round");
            }
            if (chakra.capturedAtMs() != frame.capturedAtMs()) {
                throw new IllegalArgumentException("chakra timestamp must match frame timestamp");
            }
        }
    }

    public long round() {
        return frame.round();
    }

    public long capturedAtMs() {
        return frame.capturedAtMs();
    }
}
