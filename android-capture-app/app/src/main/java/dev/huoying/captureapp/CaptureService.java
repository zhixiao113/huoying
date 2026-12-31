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
import dev.huoying.capture.FramePerformance;
import dev.huoying.capture.MatchScreens;
import dev.huoying.capture.LineupStrip;
import dev.huoying.capture.MatchLineup;
import dev.huoying.capture.VersusNameMatcher;
import dev.huoying.capture.VersusSelection;
import dev.huoying.recognition.NinjaCatalog;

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
    static final String EXTRA_POPUP = "popup";
    static final String EXTRA_BATTLE = "battle";
    static final String EXTRA_LINEUP = "lineup";
    static final String EXTRA_PERFORMANCE = "performance";
    private final MatchLineup lineup = new MatchLineup();
    static final String EXTRA_CLEANUPS = "battleCleanups";
    static final String EXTRA_PAUSED = "roundPaused";
    private final PopupAlert popup = new PopupAlert();
    private boolean usePopup;
    private final MatchScreens screens = new MatchScreens();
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
    private long battleCleanups;
    private long firstFrameMs = -1;
    private volatile long lastImageAtMs;
    private long lastStatsAtMs = -1;
    private FramePerformance performance;
    private FramePerformance.Snapshot lastPerformance;
    private volatile long bridgedFrameCount;
    private volatile long firstCompletedBridgeAtMs = Long.MIN_VALUE;
    private volatile long lastCompletedBridgeAtMs = Long.MIN_VALUE;
    private volatile CandidateCaptureSession.Stats stats;
    private CandidateCaptureSession.Stats previousBattle;
    // Diagnostic text only. Never restore a fighter or timer from a finished round.
    private volatile String lastSpecialName;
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
            usePopup = intent.getBooleanExtra(EXTRA_POPUP, false);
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
        if ((showOverlay || usePopup) && !android.provider.Settings.canDrawOverlays(this)) {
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

        // One image may still belong to the worker. acquireLatestImage needs two
        // more free slots to discard queued frames instead of processing a backlog.
        imageReader = ImageReader.newInstance(frameWidth, frameHeight, PixelFormat.RGBA_8888, 3);
        imageReader.setOnImageAvailableListener(this::onImageAvailable, captureHandler);
        playerSide = null;
        matchStatus = nameMatcher == null ? "昵称含无法比对的字符，请手选" : "尚未检测到加载页或双方血条";
        selection = new VersusSelection();
        lineup.clear();
        screens.reset();
        nextNameCheck = 0;
        if (showOverlay) {
            overlay = new BattleOverlay(this, side -> {
                selection.manual();
                matchStatus = "手动选边";
                chooseSide(side);
            }, nameMatcher != null, reminderSeconds);
        }
        // A manual-only session still needs to recognize a new VS page.
        if (nameMatcher == null) nameMatcher = new VersusNameMatcher(java.util.List.of());
        frameCount = 0;
        battleCleanups = 0;
        firstFrameMs = -1;
        lastImageAtMs = SystemClock.elapsedRealtime();
        lastStatsAtMs = -1;
        performance = null;
        lastPerformance = null;
        bridgedFrameCount = 0;
        firstCompletedBridgeAtMs = Long.MIN_VALUE;
        lastCompletedBridgeAtMs = Long.MIN_VALUE;
        stats = null;
        previousBattle = null;
        lastSpecialName = null;
        pendingImageOwner.set(null);
        virtualDisplay = projection.createVirtualDisplay(
                "HuoyingCaptureDiagnostics", frameWidth, frameHeight, density,
                0, imageReader.getSurface(), null, captureHandler);
        handler.post(tick);
        sendStats(true, null);
    }

    private synchronized void chooseSide(PlayerSide selected) {
        if (projection == null || playerSide == selected && frameBridge != null) return;
        resetSide(selected);
    }

    private synchronized void resetSide(PlayerSide selected) {
        setRound(selected, selected != null);
    }

    // A paused match retains its side, but owns no frame bridge or pending reminder.
    private synchronized void setRound(PlayerSide selected, boolean active) {
        synchronized (bridgeLock) {
            // The old worker checks bridge identity before publishing a result.
            popup.cancel();
            if (frameBridge != null) frameBridge.close();
            playerSide = selected;
            lineup.select(selected);
            screens.reset();
            if (active) {
                previousBattle = null;
                lastSpecialName = null;
            }
            frameBridge = active ? new AndroidFrameBridge(getAssets(), frameWidth, frameHeight, selected) : null;
            if (performance != null) lastPerformance = performance.snapshot(SystemClock.elapsedRealtime());
            performance = active ? new FramePerformance(SystemClock.elapsedRealtime()) : null;
            if (active || previousBattle == null) {
                lastPerformance = null;
                bridgedFrameCount = 0;
                firstCompletedBridgeAtMs = Long.MIN_VALUE;
                lastCompletedBridgeAtMs = Long.MIN_VALUE;
            }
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
        VersusSelection session = selection;
        if (playerSide != null) {
            var signal = screens.observe(plane.getBuffer(), frameWidth, frameHeight,
                    plane.getRowStride(), plane.getPixelStride(), now, frameBridge == null,
                    previousBattle != null && previousBattle.timedOut(), playerSide);
            if (signal == MatchScreens.Signal.RESULT_PENDING) return;
            if (signal == MatchScreens.Signal.MATCH_OVER) {
                handler.post(() -> {
                    if (selection == session) finishRound(true, now);
                });
                return;
            }
            if (signal == MatchScreens.Signal.RESUME) {
                handler.post(() -> resumeRound(session));
                return;
            }
        }
        var strip = LineupStrip.locate(plane.getBuffer(), frameWidth, frameHeight,
                plane.getRowStride(), plane.getPixelStride());
        var observation = nameMatcher.read(plane.getBuffer(), image.getWidth(), image.getHeight(),
                plane.getRowStride(), plane.getPixelStride(), playerSide == null, now, strip != null);
        var scan = nameMatcher.lastScan();
        if (scan == VersusNameMatcher.Scan.VS) {
            if (lineup.loading(now)) lineup.select(playerSide);
            if (strip != null) {
                long token = lineup.request();
                if (token >= 0) {
                    var sheet = strip.copy();
                    bridgeHandler.post(() -> LineupOcr.read(getAssets(), sheet, result -> lineup.complete(token, result)));
                }
            }
        }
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

    private synchronized void resumeRound(VersusSelection session) {
        if (selection != session || playerSide == null || frameBridge != null) return;
        matchStatus = "沿用本局阵营";
        resetSide(playerSide);
    }

    private synchronized void finishRound(boolean matchOver, long now) {
        if (playerSide == null) return;
        boolean release = frameBridge != null;
        synchronized (bridgeLock) {
            if (!matchOver && (stats == null || !stats.leftBattle(now))) return;
            if (stats != null) previousBattle = stats;
            // Invalidate queued decisions while retaining the side across small rounds.
            selection = new VersusSelection();
            if (matchOver) lineup.clear();
            matchStatus = matchOver ? "已确认整局结算，等待选边" : "已保留阵营，等待战斗恢复";
            if (release) battleCleanups++;
            setRound(matchOver ? null : playerSide, false);
        }
        if (release) {
            // Queue behind the final image.close(). Keep the projection for the next round.
            ImageReader reader = imageReader;
            bridgeHandler.post(() -> discardIdleBuffers(reader));
        }
        if (overlay != null) overlay.displaySide(playerSide);
    }

    private synchronized void discardIdleBuffers(ImageReader reader) {
        if (reader != null && reader == imageReader && frameBridge == null) {
            reader.discardFreeBuffers();
        }
    }

    private static boolean specialRule(CandidateCaptureSession.Stats sample) {
        return sample != null && NinjaCatalog.production().status(sample.fighter()) == NinjaCatalog.Status.MATCHED;
    }

    private void refreshTimer() {
        if (projection == null) return;
        long now = SystemClock.elapsedRealtime();
        var sample = stats;
        if (sample != null && sample.leftBattle(now)) {
            finishRound(false, now);
            sample = stats;
        }
        long remaining = sample == null ? 0 : sample.remainingMs(now);
        long deadline = sample == null ? 0 : sample.reminderDeadline();
        popup.keepOnly(deadline);
        if (reminder.due(deadline, now)) {
            if (usePopup) {
                if (!popup.show(this, deadline, remaining)) matchStatus = "无法显示提醒，请检查悬浮窗权限";
            } else VibrationAlert.pulse(this);
        }
        if (overlay != null) {
            int slots = sample == null ? -1 : sample.displaySlots(now);
            overlay.render(remaining, slots, waitingStatus(sample, now));
            if (overlay.expanded()) overlay.displayLineup(lineup.describe(false, specialRule(sample)));
        }
        // The diagnostics page must keep counting down even without new images.
        if (MainActivity.isVisible() && (lastStatsAtMs < 0 || now - lastStatsAtMs >= 250)) {
            lastStatsAtMs = now;
            sendStats(true, null);
        }
        // Run independently of new game frames, including during a frozen scene.
        long delay = reminder.nextCheckDelayMs(remaining);
        handler.postDelayed(tick, Math.max(1, delay - (SystemClock.elapsedRealtime() - now)));
    }

    private String waitingStatus(CandidateCaptureSession.Stats sample, long now) {
        if (now - lastImageAtMs >= 1_200) return "无新画面";
        if (frameBridge == null) return "等下场";
        if (lastCompletedBridgeAtMs != Long.MIN_VALUE && now - lastCompletedBridgeAtMs >= 1_200) {
            return "分析停滞";
        }
        if (sample == null) return "定位中";
        if (sample.defeated()) return "等换人";
        return "未读到豆";
    }

    private synchronized void onImageAvailable(ImageReader reader) {
        if (reader != imageReader) return;
        Image image = reader.acquireLatestImage();
        if (image == null) return;
        try {
            // Image timestamps can have a different epoch from elapsedRealtime.
            // Stamp before queueing so worker delays still count toward the stale-event guard.
            long acquiredNs = SystemClock.elapsedRealtimeNanos();
            long capturedAtMs = acquiredNs / 1_000_000;
            lastImageAtMs = capturedAtMs;
            if (firstFrameMs < 0) firstFrameMs = capturedAtMs;
            frameCount++;
            checkName(image, capturedAtMs);
            // Only this synchronized callback claims a worker. Never queue a backlog.
            var sample = stats;
            if (frameBridge != null && (sample == null || !sample.timedOut())
                    && performance.trySubmit(capturedAtMs, pendingImageOwner.get() != null)) {
                Image bridgedImage = image;
                AndroidFrameBridge current = frameBridge;
                pendingImageOwner.set(current);
                image = null;
                if (!bridgeHandler.post(() -> bridgeImage(current, bridgedImage, acquiredNs))) {
                    bridgedImage.close();
                    pendingImageOwner.compareAndSet(current, null);
                }
            }
        } finally {
            if (image != null) image.close();
        }
    }

    private void bridgeImage(AndroidFrameBridge current, Image image, long acquiredNs) {
        long capturedAtMs = acquiredNs / 1_000_000;
        try {
            synchronized (bridgeLock) {
                if (frameBridge == current) {
                    stats = frameBridge.submit(image, capturedAtMs, lineup);
                    if (stats.fighter() != null) {
                        lastSpecialName = specialRule(stats) ? stats.fighter().key() : null;
                    }
                    lineup.observe(stats, capturedAtMs);
                    if (firstCompletedBridgeAtMs == Long.MIN_VALUE) {
                        firstCompletedBridgeAtMs = capturedAtMs;
                    }
                    lastCompletedBridgeAtMs = capturedAtMs;
                    bridgedFrameCount++;
                    long finishedNs = SystemClock.elapsedRealtimeNanos();
                    boolean started = stats.outcome().substitutionDecision()
                            == dev.huoying.timer.CooldownTimer.Decision.STARTED;
                    performance.completed(finishedNs / 1_000_000, finishedNs - acquiredNs,
                            started ? capturedAtMs - (stats.deadlineMs() - CandidateCaptureSession.COOLDOWN_MS) : -1);
                    if (started) handler.post(() -> {
                        if (current != frameBridge || projection == null) return;
                        handler.removeCallbacks(tick);
                        refreshTimer();
                    });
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
                .putExtra(EXTRA_CLEANUPS, battleCleanups)
                .putExtra(EXTRA_WIDTH, frameWidth)
                .putExtra(EXTRA_HEIGHT, frameHeight)
                .putExtra(EXTRA_ELAPSED_MS, elapsedMs)
                .putExtra(EXTRA_FPS, fps)
                .putExtra(EXTRA_BRIDGED_FRAMES, bridgedFrameCount);
        var sample = frameBridge == null && previousBattle != null ? previousBattle : stats;
        update.putExtra(EXTRA_PAUSED, playerSide != null && previousBattle != null);
        update.putExtra(EXTRA_PLAYER_SIDE, playerSide == null ? "" : playerSide.name());
        update.putExtra(EXTRA_MATCH_STATUS, matchStatus);
        if (running) update.putExtra(EXTRA_LINEUP, lineup.describe(true, specialRule(sample)));
        var perf = performance == null ? lastPerformance : performance.snapshot(SystemClock.elapsedRealtime());
        if (perf != null) {
            update.putExtra(EXTRA_PERFORMANCE, String.format(java.util.Locale.ROOT,
                    "最近约 1 秒    取图 %.1f    分析 %.1f fps\n本场平均取图到分析完成 %.2f ms"
                    + "\n忙时跳过 %d 帧    同毫秒跳过 %d 帧\n上次触发回溯 %s",
                    perf.acquiredFps(), perf.analyzedFps(), perf.averageLatencyMs(), perf.busySkips(),
                    perf.timestampSkips(), perf.lastConfirmationMs() < 0 ? "无" : perf.lastConfirmationMs() + " ms"));
        }
        if (sample != null) {
            var battle = sample.battle();
            String health = switch (battle.health()) {
                case BASELINE -> "待确认";
                case STABLE -> "稳定";
                case DECREASED -> "下降";
                case UNREADABLE -> "不可读";
            };
            boolean special = specialRule(sample);
            String details = special ? "专属规则    敌方忍者  " + sample.fighter().key()
                    + "    血条  " + health + (battle.filledPixels() < 0 ? "" : " · " + battle.filledPixels() + " px")
                    + "\n血条下降 " + sample.healthDrops() + " 次    细白段 " + sample.whiteTrails() + " 次"
                    : "普通规则    仅看查克拉";
            String lastName = lastSpecialName;
            if (!special && sample.fighter() == null && frameBridge == null && lastName != null) {
                details = "上一场专属规则    " + lastName
                        + "\n血条下降 " + sample.healthDrops() + " 次    细白段 " + sample.whiteTrails() + " 次";
            }
            update.putExtra(EXTRA_BATTLE, details + "    对局  "
                    + (battle.seconds() < 0 ? "不可读" : battle.seconds() + " 秒"));
        }
        long cooldownRemainingMs = running && frameBridge != null && sample != null
                ? sample.remainingMs(SystemClock.elapsedRealtime()) : 0;
        long bridgeSpanMs = lastCompletedBridgeAtMs - firstCompletedBridgeAtMs;
        double bridgeFps = bridgeSpanMs > 0 ? (bridgedFrameCount - 1) * 1000.0 / bridgeSpanMs : 0;
        update.putExtra(EXTRA_HUD_FRAMES, sample == null ? 0L : sample.hudFrames())
                .putExtra(EXTRA_LONGEST_HUD_RUN, sample == null ? 0L : sample.longestHudRun())
                .putExtra(EXTRA_HUD_X, sample == null ? 0 : sample.firstSlotX())
                .putExtra(EXTRA_HUD_Y, sample == null ? 0 : sample.slotY())
                .putExtra(EXTRA_HUD_SPACING, sample == null ? 0 : sample.spacing())
                .putExtra(EXTRA_LAST_SLOTS, frameBridge == null || sample == null ? -1 : sample.lastSlots())
                .putExtra(EXTRA_DEFEATED, frameBridge != null && sample != null && sample.defeated())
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
        popup.cancel();
        selection = null;
        lineup.clear();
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
            if (frameBridge != null) frameBridge.close();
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
                .setContentText(getString(usePopup ? R.string.capture_popup : R.string.capture_reminder, reminderSeconds))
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
