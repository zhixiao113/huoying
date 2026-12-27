package dev.huoying.capture;

import dev.huoying.recognition.ChakraObservation;
import dev.huoying.recognition.FrameObservation;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class MediaProjectionCaptureAdapterTest {
    private static final ProjectionHandle HANDLE = new ProjectionHandle("projection-1", 4, 3);

    @Test
    void requiresAuthorizedHandleBeforeSubmittingFrames() {
        var output = new ArrayList<StructuredObservation>();
        var adapter = new MediaProjectionCaptureAdapter((frame, round) -> observation(frame, round), output::add);

        assertEquals(MediaProjectionCaptureAdapter.State.IDLE, adapter.state());
        assertThrows(IllegalStateException.class, () -> adapter.submit(frame(1_000)));

        adapter.start(HANDLE, 2);
        adapter.submit(frame(1_000));
        assertEquals(2, output.get(0).round());
        assertEquals(2, adapter.round());
    }

    @Test
    void enforcesDimensionsAndRoundIsolation() {
        var output = new ArrayList<StructuredObservation>();
        var adapter = new MediaProjectionCaptureAdapter((frame, round) -> observation(frame, round), output::add);
        adapter.start(HANDLE, 1);

        assertThrows(IllegalArgumentException.class,
                () -> adapter.submit(new CapturedFrame(10, 5, 3, PixelFormat.RGBA_8888, new byte[]{1})));
        assertEquals(2, adapter.nextRound());
        adapter.submit(frame(20));
        assertEquals(2, output.get(0).round());
    }

    @Test
    void rejectsAnalyzerOutputForAnotherRoundOrTimestamp() {
        var sink = new ArrayList<StructuredObservation>();
        var wrongRound = new MediaProjectionCaptureAdapter(
                (frame, round) -> observation(frame, round + 1), sink::add);
        wrongRound.start(HANDLE, 1);
        assertThrows(IllegalArgumentException.class, () -> wrongRound.submit(frame(10)));

        var wrongTimestamp = new MediaProjectionCaptureAdapter(
                (frame, round) -> new StructuredObservation(
                        new FrameObservation(round, frame.capturedAtMs() + 1, "", 0, 0), null), sink::add);
        wrongTimestamp.start(HANDLE, 1);
        assertThrows(IllegalArgumentException.class, () -> wrongTimestamp.submit(frame(10)));
    }

    @Test
    void rejectsDuplicateOrReorderedFrameTimestamps() {
        var adapter = new MediaProjectionCaptureAdapter((frame, round) -> observation(frame, round), ignored -> {});
        adapter.start(HANDLE, 1);
        adapter.submit(frame(20));
        assertThrows(IllegalArgumentException.class, () -> adapter.submit(frame(20)));
        assertThrows(IllegalArgumentException.class, () -> adapter.submit(frame(19)));
        adapter.submit(frame(21));
    }

    @Test
    void stopIsIdempotentAndPreventsRestart() {
        var adapter = new MediaProjectionCaptureAdapter((frame, round) -> observation(frame, round), ignored -> {});
        adapter.start(HANDLE, 1);
        adapter.stop();
        adapter.stop();
        assertEquals(MediaProjectionCaptureAdapter.State.STOPPED, adapter.state());
        assertThrows(IllegalStateException.class, () -> adapter.start(HANDLE, 1));
        assertThrows(IllegalStateException.class, () -> adapter.nextRound());
    }

    @Test
    void capturedFrameDefensivelyCopiesPayload() {
        byte[] payload = {1, 2};
        var frame = new CapturedFrame(1, 4, 3, PixelFormat.PNG, payload);
        payload[0] = 9;
        assertEquals(1, frame.data()[0]);
        byte[] returned = frame.data();
        returned[1] = 9;
        assertEquals(2, frame.data()[1]);
    }

    @Test
    void rgbaCopierRemovesRowAndPixelPadding() {
        byte[] source = new byte[2 * 11];
        // Two rows, width 2, pixel stride 5, row stride 11.
        source[0] = 1;
        source[1] = 2;
        source[2] = 3;
        source[3] = 4;
        source[5] = 5;
        source[6] = 6;
        source[7] = 7;
        source[8] = 8;
        source[11] = 9;
        source[12] = 10;
        source[13] = 11;
        source[14] = 12;
        source[16] = 13;
        source[17] = 14;
        source[18] = 15;
        source[19] = 16;
        ByteBuffer input = ByteBuffer.wrap(source);

        assertArrayEquals(
                new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16},
                RgbaFrameCopier.copy(input, 2, 2, 11, 5));
        assertEquals(0, input.position());
    }

    @Test
    void rgbaCopierRejectsTruncatedBuffer() {
        assertThrows(IllegalArgumentException.class, () ->
                RgbaFrameCopier.copy(ByteBuffer.allocate(7), 2, 1, 8, 4));
    }

    @Test
    void rgbaCopierCanScaleWithoutCopyingUnneededPixels() {
        byte[] source = new byte[4 * 4 * 4];
        for (int pixel = 0; pixel < 16; pixel++) {
            source[pixel * 4] = (byte) pixel;
            source[pixel * 4 + 1] = 1;
            source[pixel * 4 + 2] = 2;
            source[pixel * 4 + 3] = 3;
        }

        assertArrayEquals(
                new byte[]{0, 1, 2, 3, 2, 1, 2, 3, 8, 1, 2, 3, 10, 1, 2, 3},
                RgbaFrameCopier.copyScaled(ByteBuffer.wrap(source), 4, 4, 16, 4, 2, 2));
    }

    private static CapturedFrame frame(long capturedAtMs) {
        return new CapturedFrame(capturedAtMs, 4, 3, PixelFormat.RGBA_8888, new byte[]{1, 2, 3, 4});
    }

    private static StructuredObservation observation(CapturedFrame frame, long round) {
        var frameObservation = new FrameObservation(round, frame.capturedAtMs(), "宇智波鼬", 0.95, 0.91);
        var chakra = new ChakraObservation(round, frame.capturedAtMs(), 0.72, 0.88);
        return new StructuredObservation(frameObservation, chakra);
    }
}
