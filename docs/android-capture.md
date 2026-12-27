# Android screen capture boundary

`android-capture` is a pure Java 17 module that defines the boundary between a user-authorized Android `MediaProjection` stream and the existing offline recognition core.

## Why this module is platform-neutral

The repository's recognition, timer and HTTP modules currently build as Java libraries. Importing Android SDK classes into those modules would make the desktop/offline build depend on an APK toolchain. The adapter therefore accepts an opaque `ProjectionHandle` and copied `CapturedFrame` values. A future Android app owns the actual `MediaProjection`, `VirtualDisplay` and `ImageReader` objects, then forwards each frame through this boundary.

This keeps the v1 API unchanged. `ObservationSink` receives `StructuredObservation`, which contains the existing `recognition-core` `FrameObservation` and an optional `ChakraObservation`. The backend can continue converting those models to the locked `/observations` request, including an explicit `null` chakra when no bar reading is available.

## Android bridge responsibilities

1. Request consent with `MediaProjectionManager.createScreenCaptureIntent()`.
2. Only after the activity result grants consent, create a `MediaProjection` and an `ImageReader`.
3. Copy each `ImageReader` image into a `CapturedFrame`, including the actual width, height, pixel format and a monotonic local timestamp.
4. Call `MediaProjectionCaptureAdapter.submit(frame)` from the image callback.
5. Release the `Image`, `ImageReader`, `VirtualDisplay` and `MediaProjection` in the bridge's lifecycle callback.
6. Call `stop()` when the user revokes capture or leaves the capture screen.

The adapter never requests permission, touches a game, sends input events or accesses a network. A denied or revoked permission must prevent the bridge from calling `start` or `submit`. `RecognitionCoordinatorSink` can deliver structured observations into the local timer state machine without adding Android or network dependencies.

## Current scope and limitation

The module validates lifecycle and frame invariants and is covered by local JVM tests. The companion `android-capture-app` now contains the Android `MediaProjection`/`ImageReader` bridge and sends samples through an explicit `EmptyLocalFrameAnalyzer` and `RecognitionCoordinatorSink`. `CandidateChakraAnalyzer` can read the provisional four-diamond ROI from compact RGBA frames for offline inspection, with fixed candidate confidence `0.45`, so it is intentionally not wired into the APK timer path. There is no `AccessibilityService`, OCR, or production model yet. The empty analyzer is a visible placeholder so capture success is not reported as recognition success.

## Verify

```powershell
gradle :android-capture:test -PlocalRepo=D:\maven\repository --offline --no-daemon
```
