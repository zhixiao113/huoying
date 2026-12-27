package dev.huoying.capture;

import dev.huoying.recognition.FrameObservation;
import dev.huoying.recognition.OfflineRecognitionProfile;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class LocalFrameAnalyzerTest {
    private static final OfflineRecognitionProfile PROFILE = OfflineRecognitionProfile.initial();
    private static final ProjectionHandle HANDLE = new ProjectionHandle("local", 2, 1);

    @Test
    void emptyAnalyzerPreservesRoundAndTimestampWithExplicitLowConfidence() {
        var frame = frame(123);
        var observation = new EmptyLocalFrameAnalyzer().analyze(frame, 4, PROFILE);

        assertEquals(4, observation.round());
        assertEquals(123, observation.capturedAtMs());
        assertEquals("", observation.frame().opponentName());
        assertEquals(0, observation.frame().opponentConfidence());
        assertEquals(0, observation.frame().substitutionConfidence());
        assertNull(observation.chakra());
    }

    @Test
    void bindExposesLocalAnalyzerAsCaptureAnalyzerAndPassesProfile() {
        var profileSeen = new AtomicReference<OfflineRecognitionProfile>();
        LocalFrameAnalyzer local = (frame, round, profile) -> {
            profileSeen.set(profile);
            return new StructuredObservation(
                    new FrameObservation(round, frame.capturedAtMs(), "", 0, 0), null);
        };
        var sink = new ArrayList<StructuredObservation>();
        var adapter = new MediaProjectionCaptureAdapter(local.bind(PROFILE), sink::add);
        adapter.start(HANDLE, 1);
        adapter.submit(frame(456));

        assertSame(PROFILE, profileSeen.get());
        assertEquals(1, sink.size());
        assertEquals(456, sink.get(0).capturedAtMs());
    }

    @Test
    void analyzerBoundaryRejectsMissingInputsAndInvalidRound() {
        var analyzer = new EmptyLocalFrameAnalyzer();
        assertThrows(NullPointerException.class, () -> analyzer.analyze(null, 1, PROFILE));
        assertThrows(NullPointerException.class, () -> analyzer.analyze(frame(1), 1, null));
        assertThrows(IllegalArgumentException.class, () -> analyzer.analyze(frame(1), 0, PROFILE));
        assertThrows(NullPointerException.class, () -> analyzer.bind(null));
    }

    private static CapturedFrame frame(long timestamp) {
        return new CapturedFrame(timestamp, 2, 1, PixelFormat.RGBA_8888,
                new byte[]{1, 2, 3, 4, 5, 6, 7, 8});
    }
}
