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

import dev.huoying.capture.CandidateCaptureSession;
import dev.huoying.capture.CandidateCaptureSession.PlayerSide;
import dev.huoying.capture.CooldownReminder;
import dev.huoying.capture.VersusNameMatcher;
import dev.huoying.capture.VersusSelection;

import java.util.concurrent.atomic.AtomicReference;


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
    public static final String EXTRA_HUD_FRAMES = "hudFrames";
    public static final String EXTRA_LONGEST_HUD_RUN = "longestHudRun";
    public static final String EXTRA_HUD_X = "hudX";
    public static final String EXTRA_HUD_Y = "hudY";
    public static final String EXTRA_HUD_SPACING = "hudSpacing";
    public static final String EXTRA_LAST_SLOTS = "lastSlots";
    static final String EXTRA_DEFEATED = "opponentDefeated";
    public static final String EXTRA_SINGLE_DROPS = "singleDrops";
    public static final String EXTRA_LAST_DROP_TO = "lastDropTo";
    public static final String EXTRA_COOLDOWN_SKIPS = "cooldownSkips";
    public static final String EXTRA_TIME_REJECTIONS = "timeRejections";
    public static final String EXTRA_BRIDGE_FPS = "bridgeFps";
    public static final String EXTRA_COOLDOWN_REMAINING_MS = "cooldownRemainingMs";
    public static final String EXTRA_SUBSTITUTION_STARTS = "substitutionStarts";
    static final String EXTRA_PLAYER_SIDE = "playerSide";
    static final String EXTRA_PLAYER_NAME = "playerName";
    static final String EXTRA_SHOW_OVERLAY = "showOverlay";
    static final String EXTRA_REMINDER_SECONDS = "reminderSeconds";
    static final String EXTRA_MATCH_STATUS = "matchStatus";
    private String matchStatus = "";
    private VersusNameMatcher nameMatcher;
    private VersusSelection selection;
    private long nextNameCheck;
    private PlayerSide playerSide;
    private BattleOverlay overlay;
    private CooldownReminder reminder;
    private int reminderSeconds;
    private final Runnable tick = this::refreshTimer;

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
    private long firstFrameMs = -1;
    private long lastStatsAtMs = -1;
    private long lastBridgedAtMs = Long.MIN_VALUE;
    private volatile long bridgedFrameCount;
    private volatile long firstCompletedBridgeAtMs = Long.MIN_VALUE;
    private volatile long lastCompletedBridgeAtMs = Long.MIN_VALUE;
    private volatile CandidateCaptureSession.Stats stats;
    private CandidateCaptureSession.Stats previousBattle;
    private int frameWidth;
    private int frameHeight;
    private AndroidFrameBridge frameBridge;
    // The outstanding image belongs to the bridge that acquired it, even after a side change.
    private final AtomicReference<AndroidFrameBridge> pendingImageOwner = new AtomicReference<>();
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
            stopCapture("已停止采集。");
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!ACTION_START.equals(intent.getAction())) return START_NOT_STICKY;
        if (projection != null) return START_NOT_STICKY;

        try {
            reminderSeconds = intent.getIntExtra(EXTRA_REMINDER_SECONDS, CooldownReminder.DEFAULT_SECONDS);
            reminder = new CooldownReminder(reminderSeconds);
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

    private synchronized void startCapture(Intent intent) {
        if (projection != null) return;
        String name = PlayerName.normalize(intent.getStringExtra(EXTRA_PLAYER_NAME));
        if (name.isEmpty()) throw new IllegalArgumentException(getString(R.string.name_required));
        boolean showOverlay = intent.getBooleanExtra(EXTRA_SHOW_OVERLAY, true);
        if (showOverlay && !android.provider.Settings.canDrawOverlays(this)) {
            throw new IllegalStateException("请先允许悬浮窗");
        }
        nameMatcher = PlayerName.matcher(getAssets(), name);
        if (!showOverlay && nameMatcher == null) throw new IllegalArgumentException("昵称含无法比对的字符");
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
        MediaProjection currentProjection = projection;
        projection.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() {
                handler.post(() -> {
                    if (projection != currentProjection) return;
                    stopCapture("系统停止了屏幕采集。");
                    stopSelf();
                });
            }
        }, captureHandler);

        imageReader = ImageReader.newInstance(frameWidth, frameHeight, PixelFormat.RGBA_8888, 2);
        imageReader.setOnImageAvailableListener(this::onImageAvailable, captureHandler);
        playerSide = null;
        matchStatus = nameMatcher == null ? "昵称含无法比对的字符，请手选" : "尚未检测到加载页或双方血条";
        selection = new VersusSelection();
        nextNameCheck = 0;
        if (showOverlay) {
            overlay = new BattleOverlay(this, side -> {
                selection.manual();
                matchStatus = "手动选边";
                chooseSide(side);
            }, nameMatcher != null, reminderSeconds);
        }
        frameCount = 0;
        firstFrameMs = -1;
        lastStatsAtMs = -1;
        lastBridgedAtMs = Long.MIN_VALUE;
        bridgedFrameCount = 0;
        firstCompletedBridgeAtMs = Long.MIN_VALUE;
        lastCompletedBridgeAtMs = Long.MIN_VALUE;
        stats = null;
        previousBattle = null;
        pendingImageOwner.set(null);
        virtualDisplay = projection.createVirtualDisplay(
                "HuoyingCaptureDiagnostics", frameWidth, frameHeight, density,
                0, imageReader.getSurface(), null, captureHandler);
        handler.post(tick);
        sendStats(true, null);
    }

    private synchronized void chooseSide(PlayerSide selected) {
        if (projection == null || playerSide == selected) return;
        resetSide(selected);
    }

    private synchronized void resetSide(PlayerSide selected) {
        synchronized (bridgeLock) {
            // The old worker checks bridge identity before publishing a result.
            playerSide = selected;
            if (selected != null) previousBattle = null;
            frameBridge = selected == null ? null : new AndroidFrameBridge(frameWidth, frameHeight, selected);
            lastBridgedAtMs = Long.MIN_VALUE;
            bridgedFrameCount = 0;
            firstCompletedBridgeAtMs = Long.MIN_VALUE;
            lastCompletedBridgeAtMs = Long.MIN_VALUE;
            stats = null;
            reminder = new CooldownReminder(reminderSeconds);
        }
        sendStats(true, null);
    }

    // Sample synchronously while the capture thread owns the plane. Only the decision crosses threads.
    private void checkName(Image image, long now) {
        if (nameMatcher == null || now < nextNameCheck) return;
        nextNameCheck = now + 200;
        Image.Plane plane = image.getPlanes()[0];
        var observation = nameMatcher.read(plane.getBuffer(), image.getWidth(), image.getHeight(),
                plane.getRowStride(), plane.getPixelStride(), playerSide == null);
        var scan = nameMatcher.lastScan();
        VersusSelection session = selection;
        handler.post(() -> {
            if (selection != session) return;
            var change = session.observe(observation, now);
            if (change == VersusSelection.Change.NONE) {
                if (playerSide == null) {
                    // Preserve the last game result when returning to the diagnostics screen.
                    matchStatus = switch (scan) {
                        case OUTSIDE -> matchStatus;
                        case HEALTH_BARS -> "已找到血条，未定位括号内昵称";
                        case BRACKETED_NAME -> observation == VersusNameMatcher.Result.OUTSIDE
                                ? "已定位昵称，未唯一匹配" : "对战昵称待再次确认";
                        case VS -> observation == VersusNameMatcher.Result.UNKNOWN
                                ? "加载页未唯一匹配" : "加载页昵称待再次确认";
                    };
                }
                return;
            }
            // A new match also clears the old timer when our side hasn't changed.
            PlayerSide side = switch (change) {
                case LEFT -> PlayerSide.LEFT;
                case RIGHT -> PlayerSide.RIGHT;
                default -> null;
            };
            matchStatus = side == null ? "加载页未确认，继续匹配"
                    : scan == VersusNameMatcher.Scan.VS ? "加载页自动选边" : "对战自动选边";
            resetSide(side);
            if (overlay != null) overlay.displaySide(side);
        });
    }

    private synchronized void leaveBattle(long now) {
        synchronized (bridgeLock) {
            if (stats == null || !stats.leftBattle(now)) return;
            previousBattle = stats;
            // Discard queued decisions from the previous fight. Training can
            // restart without showing a VS page, so allow battle matching again.
            selection = new VersusSelection();
            matchStatus = "已退出战斗，等待下一局";
            resetSide(null);
        }
        if (overlay != null) overlay.displaySide(null);
    }

    private void refreshTimer() {
        if (projection == null) return;
        long now = SystemClock.elapsedRealtime();
        var sample = stats;
        if (sample != null && sample.leftBattle(now)) {
            leaveBattle(now);
            sample = stats;
        }
        long remaining = sample == null ? 0 : sample.remainingMs(now);
        if (sample != null && reminder.due(sample.reminderDeadline(), now)) {
            VibrationAlert.pulse(this);
        }
        if (overlay != null) {
            int slots = sample == null ? -1 : sample.displaySlots(now);
            overlay.render(remaining, slots);
        }
        // The diagnostics page must keep counting down even without new images.
        if (lastStatsAtMs < 0 || now - lastStatsAtMs >= 250) {
            lastStatsAtMs = now;
            sendStats(true, null);
        }
        // Run independently of new game frames, including during a frozen scene.
        handler.postDelayed(tick, reminder.nextCheckDelayMs(remaining));
    }

    private synchronized void onImageAvailable(ImageReader reader) {
        if (reader != imageReader) return;
        Image image = reader.acquireLatestImage();
        if (image == null) return;
        try {
            // Image timestamps can have a different epoch from elapsedRealtime.
            // Stamp before queueing so worker delays still count toward the stale-event guard.
            long capturedAtMs = SystemClock.elapsedRealtime();
            if (firstFrameMs < 0) firstFrameMs = capturedAtMs;
            frameCount++;
            checkName(image, capturedAtMs);
            // Keep the ImageReader callback responsive. Skip sampling while the
            // worker is still reading the previous image's HUD.
            if (frameBridge != null
                    && (lastBridgedAtMs == Long.MIN_VALUE || capturedAtMs - lastBridgedAtMs >= CandidateCaptureSession.SAMPLE_MS)
                    && pendingImageOwner.compareAndSet(null, frameBridge)) {
                lastBridgedAtMs = capturedAtMs;
                Image bridgedImage = image;
                AndroidFrameBridge current = frameBridge;
                image = null;
                if (!bridgeHandler.post(() -> bridgeImage(current, bridgedImage, capturedAtMs))) {
                    bridgedImage.close();
                    pendingImageOwner.compareAndSet(current, null);
                }
            }
        } finally {
            if (image != null) image.close();
        }
    }

    private void bridgeImage(AndroidFrameBridge current, Image image, long capturedAtMs) {
        try {
            synchronized (bridgeLock) {
                if (frameBridge == current) {
                    stats = frameBridge.submit(image, capturedAtMs);
                    if (firstCompletedBridgeAtMs == Long.MIN_VALUE) {
                        firstCompletedBridgeAtMs = capturedAtMs;
                    }
                    lastCompletedBridgeAtMs = capturedAtMs;
                    bridgedFrameCount++;
                }
            }
        } catch (RuntimeException error) {
            handler.post(() -> {
                if (frameBridge == current) {
                    sendStats(false, "帧桥接失败：" + error.getMessage());
                    stopCapture(null);
                    stopSelf();
                }
            });
        } finally {
            image.close();
            pendingImageOwner.compareAndSet(current, null);
        }
    }

    private synchronized void sendStats(boolean running, String message) {
        long elapsedMs = 0;
        double fps = 0;
        if (firstFrameMs >= 0) {
            elapsedMs = Math.max(0, SystemClock.elapsedRealtime() - firstFrameMs);
            fps = elapsedMs == 0 ? 0 : frameCount * 1000.0 / elapsedMs;
        }

        Intent update = new Intent(ACTION_STATS)
                .setPackage(getPackageName())
                .putExtra(EXTRA_RUNNING, running)
                .putExtra(EXTRA_FRAMES, frameCount)
                .putExtra(EXTRA_WIDTH, frameWidth)
                .putExtra(EXTRA_HEIGHT, frameHeight)
                .putExtra(EXTRA_ELAPSED_MS, elapsedMs)
                .putExtra(EXTRA_FPS, fps)
                .putExtra(EXTRA_BRIDGED_FRAMES, bridgedFrameCount);
        var sample = playerSide == null ? previousBattle : stats;
        update.putExtra(EXTRA_PLAYER_SIDE, playerSide == null ? "" : playerSide.name());
        update.putExtra(EXTRA_MATCH_STATUS, matchStatus);
        long cooldownRemainingMs = running && playerSide != null && sample != null
                ? sample.remainingMs(SystemClock.elapsedRealtime()) : 0;
        long bridgeSpanMs = lastCompletedBridgeAtMs - firstCompletedBridgeAtMs;
        double bridgeFps = bridgeSpanMs > 0 ? (bridgedFrameCount - 1) * 1000.0 / bridgeSpanMs : 0;
        update.putExtra(EXTRA_HUD_FRAMES, sample == null ? 0L : sample.hudFrames())
                .putExtra(EXTRA_LONGEST_HUD_RUN, sample == null ? 0L : sample.longestHudRun())
                .putExtra(EXTRA_HUD_X, sample == null ? 0 : sample.firstSlotX())
                .putExtra(EXTRA_HUD_Y, sample == null ? 0 : sample.slotY())
                .putExtra(EXTRA_HUD_SPACING, sample == null ? 0 : sample.spacing())
                .putExtra(EXTRA_LAST_SLOTS, playerSide == null || sample == null ? -1 : sample.lastSlots())
                .putExtra(EXTRA_DEFEATED, playerSide != null && sample != null && sample.defeated())
                .putExtra(EXTRA_SINGLE_DROPS, sample == null ? 0L : sample.singleDrops())
                .putExtra(EXTRA_LAST_DROP_TO, sample == null ? -1 : sample.lastDropTo())
                .putExtra(EXTRA_COOLDOWN_SKIPS, sample == null ? 0L : sample.cooldownSkips())
                .putExtra(EXTRA_TIME_REJECTIONS, sample == null ? 0L : sample.timeRejections())
                .putExtra(EXTRA_COOLDOWN_REMAINING_MS, cooldownRemainingMs)
                .putExtra(EXTRA_SUBSTITUTION_STARTS, sample == null ? 0L : sample.starts())
                .putExtra(EXTRA_BRIDGE_FPS, bridgeFps);
        if (message != null) update.putExtra(EXTRA_MESSAGE, message);
        sendBroadcast(update);
    }

    private synchronized void stopCapture(String message) {
        handler.removeCallbacks(tick);
        selection = null;
        nameMatcher = null;
        if (overlay != null) {
            overlay.close();
            overlay = null;
        }
        if (virtualDisplay != null) {
            virtualDisplay.release();
            virtualDisplay = null;
        }
        synchronized (bridgeLock) {
            frameBridge = null;
        }
        if (imageReader != null) {
            imageReader.setOnImageAvailableListener(null, null);
            imageReader.close();
            imageReader = null;
        }
        pendingImageOwner.set(null);
        if (projection != null) {
            projection.stop();
            projection = null;
        }
        if (message != null) sendStats(false, message);
    }

    private Notification buildNotification() {
        return new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle(getApplicationInfo().loadLabel(getPackageManager()))
                .setContentText(getString(R.string.capture_reminder, reminderSeconds))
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
