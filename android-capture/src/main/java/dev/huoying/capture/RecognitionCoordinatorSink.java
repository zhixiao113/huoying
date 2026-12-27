package dev.huoying.capture;

import dev.huoying.recognition.RecognitionCoordinator;

import java.util.Objects;

/**
 * Delivers captured structured observations to the local recognition state
 * machine and retains the latest outcome for a platform UI or diagnostics
 * reporter.
 *
 * <p>The sink deliberately contains no Android or network dependency. A
 * platform bridge can use it as the {@link ObservationSink} passed to
 * {@link MediaProjectionCaptureAdapter}, while a separate listener can read
 * the latest outcome on its own scheduling thread.</p>
 */
public final class RecognitionCoordinatorSink implements ObservationSink {
    private final RecognitionCoordinator coordinator;
    private long observationCount;
    private RecognitionCoordinator.Outcome lastOutcome;

    public RecognitionCoordinatorSink(RecognitionCoordinator coordinator) {
        this.coordinator = Objects.requireNonNull(coordinator, "coordinator");
    }

    @Override
    public synchronized void accept(StructuredObservation observation) {
        Objects.requireNonNull(observation, "observation");
        lastOutcome = coordinator.accept(observation.frame(), observation.chakra());
        observationCount++;
    }

    public RecognitionCoordinator coordinator() {
        return coordinator;
    }

    public synchronized long observationCount() {
        return observationCount;
    }

    public synchronized RecognitionCoordinator.Outcome lastOutcome() {
        return lastOutcome;
    }
}
