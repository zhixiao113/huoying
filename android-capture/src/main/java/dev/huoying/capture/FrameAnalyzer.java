package dev.huoying.capture;

/** Converts one local captured image into the existing recognition-core models. */
@FunctionalInterface
public interface FrameAnalyzer {
    StructuredObservation analyze(CapturedFrame frame, long round);
}
