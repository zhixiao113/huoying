package dev.huoying.captureapp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import dev.huoying.capture.CandidateLocalFrameAnalyzer;
import dev.huoying.capture.CandidateChakraAnalyzer;
import dev.huoying.capture.CandidateSubstitutionAnalyzer;
import dev.huoying.capture.RecognitionCoordinatorSink;
import dev.huoying.recognition.OfflineRecognitionProfile;
import dev.huoying.recognition.RecognitionCoordinator;
import dev.huoying.recognition.ChakraRule;
import dev.huoying.timer.CooldownRule;
import dev.huoying.timer.CooldownTimer;

import java.util.concurrent.atomic.AtomicBoolean;


/** Owns the MediaProjection lifetime in the required foreground service. */
public final class CaptureService extends Service {
    public static final String ACTION_START = "dev.huoying.captureapp.START";
    public static final String ACTION_STOP = "dev.huoying.captureapp.STOP";
    public static final String ACTION_STATS = "dev.huoying.captureapp.STATS";
    public static final String EXTRA_RESULT_CODE = "resultCode";
    public static final String EXTRA_RESULT_DATA = "resultData";
    public static final String EXTRA_WIDTH = "width";
    public static final String EXTRA_HEIGHT = "height";
    public static final String EXTRA_DENSITY = "density";
    public static final String EXTRA_MESSAGE = "message";
    public static final String EXTRA_RUNNING = "running";
    public static final String EXTRA_FRAMES = "frames";
    public static final String EXTRA_ELAPSED_MS = "elapsedMs";
    public static final String EXTRA_FPS = "fps";
    public static final String EXTRA_BRIDGED_FRAMES = "bridgedFrames";
    public static final String EXTRA_RECOGNITION_FRAMES = "recognitionFrames";
    public static final String EXTRA_RECOGNITION_STATUS = "recognitionStatus";
    public static final String EXTRA_CHAKRA_STATUS = "chakraStatus";
    public static final String EXTRA_RECOGNITION_MODE = "recognitionMode";
    public static final String EXTRA_SUBSTITUTION_CANDIDATE = "substitutionCandidate";
    public static final String EXTRA_BRIDGE_FPS = "bridgeFps";
    public static final String EXTRA_COOLDOWN_ACTIVE = "cooldownActive";
    public static final String EXTRA_COOLDOWN_REMAINING_MS = "cooldownRemainingMs";
    public static final String EXTRA_SUBSTITUTION_STARTS = "substitutionStarts";

    private static final String CHANNEL_ID = "capture_diagnostics";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private HandlerThread captureThread;
    private Handler captureHandler;
    private HandlerThread bridgeThread;
    private Handler bridgeHandler;
    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private long frameCount;
    private long firstFrameNs;
    private long lastBridgedAtMs = Long.MIN_VALUE;
    private volatile long bridgedFrameCount;
    private volatile long firstCompletedBridgeAtMs = Long.MIN_VALUE;
    private volatile long lastCompletedBridgeAtMs = Long.MIN_VALUE;
    private volatile long substitutionStartCount;
    private int frameWidth;
    private int frameHeight;
    private AndroidFrameBridge frameBridge;
    private volatile CandidateLocalFrameAnalyzer localAnalyzer;
    private volatile RecognitionCoordinatorSink recognitionSink;
    private final AtomicBoolean bridgePending = new AtomicBoolean();
    private final Object bridgeLock = new Object();

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        captureThread = new HandlerThread("huoying-capture");
        captureThread.start();
        captureHandler = new Handler(captureThread.getLooper());
        bridgeThread = new HandlerThread("huoying-frame-bridge");
        bridgeThread.start();
        bridgeHandler = new Handler(bridgeThread.getLooper());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        if (ACTION_STOP.equals(intent.getAction())) {
            stopCapture(null);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!ACTION_START.equals(intent.getAction())) return START_NOT_STICKY;

        try {
            startForeground(
                    1001,
                    buildNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            startCapture(intent);
        } catch (RuntimeException error) {
            sendStats(false, "启动采集失败：" + error.getMessage());
            stopCapture(null);
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void startCapture(Intent intent) {
        if (projection != null) return;
        frameWidth = intent.getIntExtra(EXTRA_WIDTH, 0);
        frameHeight = intent.getIntExtra(EXTRA_HEIGHT, 0);
        int density = intent.getIntExtra(EXTRA_DENSITY, 0);
        int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0);
        Intent resultData = getParcelableIntent(intent, EXTRA_RESULT_DATA);
        if (frameWidth <= 0 || frameHeight <= 0 || density <= 0 || resultData == null) {
            throw new IllegalArgumentException("缺少屏幕采集授权参数");
        }

        MediaProjectionManager manager =
                (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        projection = manager.getMediaProjection(resultCode, resultData);
        if (projection == null) throw new IllegalStateException("MediaProjection unavailable");
        projection.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() {
                handler.post(() -> {
                    sendStats(false, "系统停止了屏幕采集。");
                    stopCapture(null);
                    stopSelf();
                });
            }
        }, captureHandler);

        imageReader = ImageReader.newInstance(frameWidth, frameHeight, PixelFormat.RGBA_8888, 2);
        imageReader.setOnImageAvailableListener(this::onImageAvailable, captureHandler);
        var profile = new OfflineRecognitionProfile(
                0.90, CandidateSubstitutionAnalyzer.CANDIDATE_CONFIDENCE, 2, 150);
        var timer = new CooldownTimer(
                new CooldownRule("huoying", "substitution", 15_000,
                        CandidateSubstitutionAnalyzer.CANDIDATE_CONFIDENCE, 1_000),
                SystemClock::elapsedRealtime);
        recognitionSink = new RecognitionCoordinatorSink(
                RecognitionCoordinator.fused(
                        timer, profile, new ChakraRule(CandidateChakraAnalyzer.CANDIDATE_CONFIDENCE,
                                0.25, 250)));
        localAnalyzer = new CandidateLocalFrameAnalyzer();
        frameBridge = new AndroidFrameBridge(
                320,
                180,
                localAnalyzer.bind(profile),
                recognitionSink);
        virtualDisplay = projection.createVirtualDisplay(
                "HuoyingCaptureDiagnostics", frameWidth, frameHeight, density,
                0, imageReader.getSurface(), null, captureHandler);
        frameCount = 0;
        firstFrameNs = 0;
        lastBridgedAtMs = Long.MIN_VALUE;
        bridgedFrameCount = 0;
        firstCompletedBridgeAtMs = Long.MIN_VALUE;
        lastCompletedBridgeAtMs = Long.MIN_VALUE;
        substitutionStartCount = 0;
        bridgePending.set(false);
        sendStats(true, null);
    }

    private void onImageAvailable(ImageReader reader) {
        Image image = reader.acquireLatestImage();
        if (image == null) return;
        try {
            long timestamp = image.getTimestamp();
            if (firstFrameNs == 0) firstFrameNs = timestamp;
            frameCount++;
            long capturedAtMs = timestamp / 1_000_000L;
            // Keep the ImageReader callback responsive. Pixel copying runs on a
            // separate worker and drops a sample when the previous copy is busy.
            if ((lastBridgedAtMs == Long.MIN_VALUE || capturedAtMs - lastBridgedAtMs >= 67)
                    && bridgePending.compareAndSet(false, true)) {
                lastBridgedAtMs = capturedAtMs;
                Image bridgedImage = image;
                image = null;
                if (!bridgeHandler.post(() -> bridgeImage(bridgedImage))) {
                    bridgePending.set(false);
                    bridgedImage.close();
                }
            }
            long elapsedMs = Math.max(0, (timestamp - firstFrameNs) / 1_000_000);
            double fps = elapsedMs == 0 ? 0 : frameCount * 1000.0 / elapsedMs;
            sendStats(true, null, elapsedMs, fps);
        } finally {
            if (image != null) image.close();
        }
    }

    private void bridgeImage(Image image) {
        try {
            synchronized (bridgeLock) {
                if (frameBridge != null) {
                    frameBridge.submit(image);
                    long completedAtMs = image.getTimestamp() / 1_000_000L;
                    RecognitionCoordinatorSink sink = recognitionSink;
                    var outcome = sink == null ? null : sink.lastOutcome();
                    if (outcome != null
                            && outcome.substitutionDecision() == CooldownTimer.Decision.STARTED) {
                        substitutionStartCount++;
                    }
                    if (firstCompletedBridgeAtMs == Long.MIN_VALUE) {
                        firstCompletedBridgeAtMs = completedAtMs;
                    }
                    lastCompletedBridgeAtMs = completedAtMs;
                    bridgedFrameCount++;
                }
            }
        } catch (RuntimeException error) {
            handler.post(() -> {
                if (frameBridge != null) {
                    sendStats(false, "帧桥接失败：" + error.getMessage());
                    stopCapture(null);
                    stopSelf();
                }
            });
        } finally {
            image.close();
            bridgePending.set(false);
        }
    }

    private void sendStats(boolean running, String message) {
        long elapsedMs = 0;
        double fps = 0;
        if (firstFrameNs != 0) {
            elapsedMs = Math.max(0, (System.nanoTime() - firstFrameNs) / 1_000_000);
            fps = elapsedMs == 0 ? 0 : frameCount * 1000.0 / elapsedMs;
        }
        sendStats(running, message, elapsedMs, fps);
    }

    private void sendStats(boolean running, String message, long elapsedMs, double fps) {
        Intent update = new Intent(ACTION_STATS)
                .setPackage(getPackageName())
                .putExtra(EXTRA_RUNNING, running)
                .putExtra(EXTRA_FRAMES, frameCount)
                .putExtra(EXTRA_WIDTH, frameWidth)
                .putExtra(EXTRA_HEIGHT, frameHeight)
                .putExtra(EXTRA_ELAPSED_MS, elapsedMs)
                .putExtra(EXTRA_FPS, fps)
                .putExtra(EXTRA_BRIDGED_FRAMES, bridgedFrameCount);
        RecognitionCoordinatorSink sink = recognitionSink;
        long recognitionFrames = sink == null ? 0 : sink.observationCount();
        String recognitionStatus = "DISABLED";
        String chakraStatus = "RESET";
        var outcome = sink == null ? null : sink.lastOutcome();
        boolean cooldownActive = outcome != null && outcome.snapshot().active();
        long cooldownRemainingMs = outcome == null ? 0 : outcome.snapshot().remainingMs();
        if (outcome != null) {
            recognitionStatus = outcome.substitutionDecision().name();
            chakraStatus = outcome.chakraDecision().name();
        }
        CandidateLocalFrameAnalyzer analyzer = localAnalyzer;
        boolean substitutionCandidate = analyzer != null && analyzer.lastEvidence().candidate();
        long bridgeSpanMs = lastCompletedBridgeAtMs - firstCompletedBridgeAtMs;
        double bridgeFps = bridgeSpanMs > 0 ? (bridgedFrameCount - 1) * 1000.0 / bridgeSpanMs : 0;
        update.putExtra(EXTRA_RECOGNITION_FRAMES, recognitionFrames)
                .putExtra(EXTRA_RECOGNITION_STATUS, recognitionStatus)
                .putExtra(EXTRA_CHAKRA_STATUS, chakraStatus)
                .putExtra(EXTRA_RECOGNITION_MODE, CandidateLocalFrameAnalyzer.MODE)
                .putExtra(EXTRA_SUBSTITUTION_CANDIDATE, substitutionCandidate)
                .putExtra(EXTRA_COOLDOWN_ACTIVE, cooldownActive)
                .putExtra(EXTRA_COOLDOWN_REMAINING_MS, cooldownRemainingMs)
                .putExtra(EXTRA_SUBSTITUTION_STARTS, substitutionStartCount)
                .putExtra(EXTRA_BRIDGE_FPS, bridgeFps);
        if (message != null) update.putExtra(EXTRA_MESSAGE, message);
        sendBroadcast(update);
    }

    private void stopCapture(String message) {
        if (virtualDisplay != null) {
            virtualDisplay.release();
            virtualDisplay = null;
        }
        if (imageReader != null) {
            imageReader.close();
            imageReader = null;
        }
        if (bridgeHandler != null) {
            bridgeHandler.removeCallbacksAndMessages(null);
        }
        synchronized (bridgeLock) {
            if (frameBridge != null) {
                frameBridge.close();
                frameBridge = null;
            }
            localAnalyzer = null;
            recognitionSink = null;
        }
        bridgePending.set(false);
        if (projection != null) {
            projection.stop();
            projection = null;
        }
        if (message != null) sendStats(false, message);
    }

    private Notification buildNotification() {
        return new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("火影屏幕采集诊断")
                .setContentText("正在统计屏幕帧流")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setOngoing(true)
                .build();
    }

    private void createNotificationChannel() {
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "屏幕采集诊断", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }

    private static Intent getParcelableIntent(Intent source, String key) {
        if (Build.VERSION.SDK_INT >= 33) {
            return source.getParcelableExtra(key, Intent.class);
        }
        return source.getParcelableExtra(key);
    }

    @Override
    public void onDestroy() {
        stopCapture(null);
        if (captureThread != null) {
            captureThread.quitSafely();
            captureThread = null;
            captureHandler = null;
        }
        if (bridgeThread != null) {
            bridgeThread.quitSafely();
            bridgeThread = null;
            bridgeHandler = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
