package dev.huoying.automation;

/** Pixel bounds of the actual content, excluding window chrome and letterboxing. */
public record ContentRect(int left, int top, int width, int height) {

    public ContentRect {
        if (width < 1 || height < 1
                || (long) left + width - 1 > Integer.MAX_VALUE
                || (long) top + height - 1 > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Content must have positive size and valid pixel bounds");
        }
    }

    public boolean contains(int x, int y) {
        return x >= left && (long) x - left < width
                && y >= top && (long) y - top < height;
    }

    public boolean contains(ContentRect other) {
        return contains(other.left, other.top)
                && contains(other.left + (other.width - 1), other.top + (other.height - 1));
    }
}
