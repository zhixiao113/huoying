package dev.huoying.capture;

/** Receives structured observations for local delivery to recognition and API layers. */
@FunctionalInterface
public interface ObservationSink {
    void accept(StructuredObservation observation);
}
