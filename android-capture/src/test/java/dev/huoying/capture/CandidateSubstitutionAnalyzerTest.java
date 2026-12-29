package dev.huoying.capture;

import dev.huoying.recognition.OfflineRecognitionProfile;
import dev.huoying.timer.CooldownRule;
import dev.huoying.timer.CooldownTimer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CandidateSubstitutionAnalyzerTest {
    @Test
    void reportsCompactSmokeAsLowConfidenceCandidate() {
        var analyzer = new CandidateSubstitutionAnalyzer();
        var result = analyzer.analyze(frame(100, smokeFrame()));

        assertTrue(result.candidate());
        assertFalse(result.broadFlash());
        assertEquals(CandidateSubstitutionAnalyzer.CANDIDATE_CONFIDENCE, result.confidence());
        assertTrue(result.confidence() < OfflineRecognitionProfile.initial().minSubstitutionConfidence());
        assertEquals(160, result.centerX(), 2);
    }

    @Test
    void separatesSmokeFromThinConnectedHitEffectsOnBusyFrames() {
        byte[] data = smokeFrame();
        for (int y = 85; y < 95; y++) {
            for (int x = 0; x < 320; x++) {
                int offset = (y * 320 + x) * 4;
                java.util.Arrays.fill(data, offset, offset + 3, (byte) 237);
            }
        }
        var result = new CandidateSubstitutionAnalyzer().analyze(frame(100, data));
        assertTrue(result.candidate());
        assertEquals(160, result.centerX(), 2);
        assertTrue(result.area() < 4400);
    }

    @Test
    void rejectsBroadFlashAndSuppressesNearbySmoke() {
        var analyzer = new CandidateSubstitutionAnalyzer();
        assertTrue(analyzer.analyze(frame(100, solid(235))).broadFlash());
        assertFalse(analyzer.analyze(frame(200, smokeFrame())).candidate());
        assertTrue(analyzer.analyze(frame(400, smokeFrame())).candidate());
    }

    @Test
    void resetsTemporalContinuityAfterLongFrameGapAndRejectsMalformedLayout() {
        var analyzer = new CandidateSubstitutionAnalyzer();
        assertTrue(analyzer.analyze(frame(100, smokeFrame())).candidate());
        // A long gap clears the stale center, so a fresh candidate may start.
        assertTrue(analyzer.analyze(frame(500, smokeFrame())).candidate());

        var invalid = new CapturedFrame(600, 160, 90, PixelFormat.RGBA_8888, new byte[160 * 90 * 4]);
        assertFalse(analyzer.analyze(invalid).candidate());
    }

    @Test
    void candidateConfidenceCannotStartProductionCooldown() {
        long[] now = {1_000};
        var timer = new CooldownTimer(new CooldownRule("test", "substitution", 15_000, 0.90, 1_000),
                () -> now[0]);
        var analyzer = new CandidateLocalFrameAnalyzer();
        var profile = OfflineRecognitionProfile.initial();
        var sink = new RecognitionCoordinatorSink(
                new dev.huoying.recognition.RecognitionCoordinator(timer, profile));
        var adapter = new MediaProjectionCaptureAdapter(analyzer.bind(profile), sink);
        adapter.start(new ProjectionHandle("test", 320, 180), 1);
        adapter.submit(frame(900, smokeFrame()));

        assertEquals(CooldownTimer.Decision.LOW_CONFIDENCE,
                sink.lastOutcome().substitutionDecision());
        assertFalse(sink.lastOutcome().snapshot().active());
        adapter.stop();
    }

    private static CapturedFrame frame(long time, byte[] data) {
        return new CapturedFrame(time, 320, 180, PixelFormat.RGBA_8888, data);
    }

    private static byte[] solid(int value) {
        byte[] data = new byte[320 * 180 * 4];
        for (int index = 0; index < data.length; index += 4) {
            data[index] = (byte) value;
            data[index + 1] = (byte) value;
            data[index + 2] = (byte) value;
            data[index + 3] = (byte) 0xff;
        }
        return data;
    }

    private static byte[] smokeFrame() {
        byte[] data = solid(0);
        for (int y = 55; y < 125; y++) {
            for (int x = 125; x < 195; x++) {
                int dx = x - 160;
                int dy = y - 90;
                if (dx * dx + dy * dy > 33 * 33) continue;
                int offset = (y * 320 + x) * 4;
                data[offset] = (byte) 237;
                data[offset + 1] = (byte) 237;
                data[offset + 2] = (byte) 237;
            }
        }
        return data;
    }
}
