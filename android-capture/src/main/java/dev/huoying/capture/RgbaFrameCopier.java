package dev.huoying.capture;

import java.nio.ByteBuffer;
import java.util.Objects;

/** Copies an RGBA ImageReader plane into tightly packed immutable pixel bytes. */
public final class RgbaFrameCopier {
    private static final int CHANNEL_BYTES = 4;

    private RgbaFrameCopier() {
    }

    /**
     * Copies {@code width * height} RGBA pixels while ignoring row and pixel padding.
     * The source buffer is duplicated, so its position is unchanged.
     */
    public static byte[] copy(ByteBuffer source, int width, int height, int rowStride, int pixelStride) {
        Objects.requireNonNull(source, "source");
        if (width < 1 || height < 1) throw new IllegalArgumentException("dimensions must be positive");
        if (pixelStride < CHANNEL_BYTES) {
            throw new IllegalArgumentException("pixelStride must contain four RGBA bytes");
        }
        long minimumRowBytes = (long) width * pixelStride;
        if (rowStride < minimumRowBytes || rowStride < CHANNEL_BYTES) {
            throw new IllegalArgumentException("rowStride is smaller than the requested row");
        }
        long requiredBytes = (long) (height - 1) * rowStride + (long) (width - 1) * pixelStride
                + CHANNEL_BYTES;
        if (requiredBytes > source.remaining()) {
            throw new IllegalArgumentException("source buffer is smaller than the image layout");
        }

        byte[] output = new byte[Math.multiplyExact(Math.multiplyExact(width, height), CHANNEL_BYTES)];
        ByteBuffer input = source.duplicate();
        int destination = 0;
        for (int y = 0; y < height; y++) {
            int rowOffset = y * rowStride;
            for (int x = 0; x < width; x++) {
                int pixelOffset = rowOffset + x * pixelStride;
                input.position(pixelOffset);
                input.get(output, destination, CHANNEL_BYTES);
                destination += CHANNEL_BYTES;
            }
        }
        return output;
    }

    /** Copies a nearest-neighbour scaled RGBA frame without materializing the full source image. */
    public static byte[] copyScaled(
            ByteBuffer source,
            int sourceWidth,
            int sourceHeight,
            int rowStride,
            int pixelStride,
            int targetWidth,
            int targetHeight) {
        Objects.requireNonNull(source, "source");
        if (sourceWidth < 1 || sourceHeight < 1 || targetWidth < 1 || targetHeight < 1) {
            throw new IllegalArgumentException("dimensions must be positive");
        }
        if (targetWidth > sourceWidth || targetHeight > sourceHeight) {
            throw new IllegalArgumentException("scaled dimensions must not exceed source dimensions");
        }
        validateLayout(source, sourceWidth, sourceHeight, rowStride, pixelStride);

        byte[] output = new byte[Math.multiplyExact(Math.multiplyExact(targetWidth, targetHeight), CHANNEL_BYTES)];
        ByteBuffer input = source.duplicate();
        if (pixelStride == CHANNEL_BYTES) {
            copyScaledPackedRgba(input, sourceWidth, sourceHeight, rowStride,
                    targetWidth, targetHeight, output);
            return output;
        }
        int destination = 0;
        for (int y = 0; y < targetHeight; y++) {
            int sourceY = (int) ((long) y * sourceHeight / targetHeight);
            int rowOffset = sourceY * rowStride;
            for (int x = 0; x < targetWidth; x++) {
                int sourceX = (int) ((long) x * sourceWidth / targetWidth);
                input.position(rowOffset + sourceX * pixelStride);
                input.get(output, destination, CHANNEL_BYTES);
                destination += CHANNEL_BYTES;
            }
        }
        return output;
    }

    private static void copyScaledPackedRgba(
            ByteBuffer input,
            int sourceWidth,
            int sourceHeight,
            int rowStride,
            int targetWidth,
            int targetHeight,
            byte[] output) {
        byte[] row = new byte[Math.multiplyExact(sourceWidth, CHANNEL_BYTES)];
        int destination = 0;
        for (int y = 0; y < targetHeight; y++) {
            int sourceY = (int) ((long) y * sourceHeight / targetHeight);
            input.position(sourceY * rowStride);
            input.get(row, 0, row.length);
            for (int x = 0; x < targetWidth; x++) {
                int sourceX = (int) ((long) x * sourceWidth / targetWidth);
                int sourceOffset = sourceX * CHANNEL_BYTES;
                output[destination++] = row[sourceOffset];
                output[destination++] = row[sourceOffset + 1];
                output[destination++] = row[sourceOffset + 2];
                output[destination++] = row[sourceOffset + 3];
            }
        }
    }

    private static void validateLayout(ByteBuffer source, int width, int height, int rowStride, int pixelStride) {
        if (pixelStride < CHANNEL_BYTES) {
            throw new IllegalArgumentException("pixelStride must contain four RGBA bytes");
        }
        long minimumRowBytes = (long) width * pixelStride;
        if (rowStride < minimumRowBytes || rowStride < CHANNEL_BYTES) {
            throw new IllegalArgumentException("rowStride is smaller than the requested row");
        }
        long requiredBytes = (long) (height - 1) * rowStride + (long) (width - 1) * pixelStride
                + CHANNEL_BYTES;
        if (requiredBytes > source.remaining()) {
            throw new IllegalArgumentException("source buffer is smaller than the image layout");
        }
    }
}
