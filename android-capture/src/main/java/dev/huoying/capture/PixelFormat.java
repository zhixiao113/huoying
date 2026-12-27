package dev.huoying.capture;

/**
 * Pixel payload formats accepted from the platform capture bridge.
 * The adapter deliberately does not depend on Android SDK classes.
 */
public enum PixelFormat {
    RGBA_8888,
    RGB_565,
    PNG
}
