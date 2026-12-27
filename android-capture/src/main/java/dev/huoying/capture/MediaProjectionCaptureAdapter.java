package dev.huoying.capture;

import java.util.Objects;

/**
 * Platform-neutral boundary for a user-authorized MediaProjection stream.
 *
 * <p>An Android app remains responsible for requesting consent through
 * MediaProjectionManager, creating an ImageReader, copying each image into a
 * {@link CapturedFrame}, and calling {@link #submit(CapturedFrame)}. This class
 * keeps permission, lifecycle, round isolation, and structured output rules in
 * one testable place without importing the Android SDK into the Java core.</p>
 */
public final class MediaProjectionCaptureAdapter implements AutoCloseable {
    public enum State { IDLE, RUNNING, STOPPED }

    private final FrameAnalyzer analyzer;
    private final ObservationSink sink;
    private State state = State.IDLE;
    private ProjectionHandle projection;
    private long round = 1;
    private long lastCapturedAtMs = Long.MIN_VALUE;

    public MediaProjectionCaptureAdapter(FrameAnalyzer analyzer, ObservationSink sink) {
        this.analyzer = Objects.requireNonNull(analyzer, "analyzer");
        this.sink = Objects.requireNonNull(sink, "sink");
    }

    /** Starts a stream after Android has obtained user consent. */
    public synchronized void start(ProjectionHandle handle, long initialRound) {
        if (state == State.RUNNING) throw new IllegalStateException("capture is already running");
        if (state == State.STOPPED) throw new IllegalStateException("capture cannot be restarted after stop");
        if (initialRound < 1) throw new IllegalArgumentException("initialRound must be positive");
        projection = Objects.requireNonNull(handle, "handle");
        round = initialRound;
        lastCapturedAtMs = Long.MIN_VALUE;
        state = State.RUNNING;
    }

    /** Copies one frame through the analyzer and emits its structured result. */
    public synchronized void submit(CapturedFrame frame) {
        requireRunning();
        frame = Objects.requireNonNull(frame, "frame");
        if (frame.width() != projection.width() || frame.height() != projection.height()) {
            throw new IllegalArgumentException("frame dimensions do not match projection");
        }
        if (frame.capturedAtMs() <= lastCapturedAtMs) {
            throw new IllegalArgumentException("frame capturedAtMs must be strictly increasing");
        }
        StructuredObservation observation = Objects.requireNonNull(
                analyzer.analyze(frame, round), "analyzer returned null");
        if (observation.round() != round) {
            throw new IllegalArgumentException("analyzer returned an observation for another round");
        }
        if (observation.capturedAtMs() != frame.capturedAtMs()) {
            throw new IllegalArgumentException("analyzer changed capturedAtMs");
        }
        lastCapturedAtMs = frame.capturedAtMs();
        sink.accept(observation);
    }

    /** Advances the game round while retaining the same authorized projection. */
    public synchronized long nextRound() {
        requireRunning();
        if (round == Long.MAX_VALUE) throw new IllegalStateException("round overflow");
        return ++round;
    }

    public synchronized State state() {
        return state;
    }

    public synchronized long round() {
        return round;
    }

    public synchronized ProjectionHandle projection() {
        return projection;
    }

    /** Stops delivery and releases the opaque handle reference. */
    public synchronized void stop() {
        if (state == State.STOPPED) return;
        projection = null;
        state = State.STOPPED;
    }

    @Override
    public void close() {
        stop();
    }

    private void requireRunning() {
        if (state != State.RUNNING || projection == null) {
            throw new IllegalStateException("capture is not running");
        }
    }
}
