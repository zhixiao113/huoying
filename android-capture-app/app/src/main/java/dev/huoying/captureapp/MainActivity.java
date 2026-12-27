package dev.huoying.captureapp;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.net.Uri;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/** Minimal on-device capture diagnostic. It validates the Android bridge only. */
public final class MainActivity extends Activity {
    private static final int REQUEST_CAPTURE = 1001;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private TextView status;
    private Button startButton;
    private Button stopButton;
    private Button updateButton;
    private Button releaseButton;
    private TextView updateStatus;
    private MediaProjectionManager projectionManager;
    private int frameWidth;
    private int frameHeight;
    private final BroadcastReceiver statsReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!CaptureService.ACTION_STATS.equals(intent.getAction())) return;
            boolean running = intent.getBooleanExtra(CaptureService.EXTRA_RUNNING, false);
            String message = intent.getStringExtra(CaptureService.EXTRA_MESSAGE);
            if (message != null) {
                status.setText(message);
                startButton.setEnabled(true);
                stopButton.setEnabled(false);
                return;
            }
            frameWidth = intent.getIntExtra(CaptureService.EXTRA_WIDTH, frameWidth);
            frameHeight = intent.getIntExtra(CaptureService.EXTRA_HEIGHT, frameHeight);
            if (!running) {
                status.setText("已停止采集。");
                startButton.setEnabled(true);
                stopButton.setEnabled(false);
                return;
            }
            long frames = intent.getLongExtra(CaptureService.EXTRA_FRAMES, 0);
            long bridgedFrames = intent.getLongExtra(CaptureService.EXTRA_BRIDGED_FRAMES, 0);
            long recognitionFrames = intent.getLongExtra(CaptureService.EXTRA_RECOGNITION_FRAMES, 0);
            long elapsedMs = intent.getLongExtra(CaptureService.EXTRA_ELAPSED_MS, 0);
            double fps = intent.getDoubleExtra(CaptureService.EXTRA_FPS, 0);
            double bridgeFps = intent.getDoubleExtra(CaptureService.EXTRA_BRIDGE_FPS, 0);
            String recognitionStatus = intent.getStringExtra(CaptureService.EXTRA_RECOGNITION_STATUS);
            String chakraStatus = intent.getStringExtra(CaptureService.EXTRA_CHAKRA_STATUS);
            String recognitionMode = intent.getStringExtra(CaptureService.EXTRA_RECOGNITION_MODE);
            boolean substitutionCandidate = intent.getBooleanExtra(
                    CaptureService.EXTRA_SUBSTITUTION_CANDIDATE, false);
            boolean cooldownActive = intent.getBooleanExtra(CaptureService.EXTRA_COOLDOWN_ACTIVE, false);
            long cooldownRemainingMs = intent.getLongExtra(
                    CaptureService.EXTRA_COOLDOWN_REMAINING_MS, 0);
            long substitutionStarts = intent.getLongExtra(
                    CaptureService.EXTRA_SUBSTITUTION_STARTS, 0);
            status.setText(String.format(Locale.ROOT,
                    "采集中\n尺寸 %d×%d\n采集帧数 %d（%.1f fps）\n低分辨率分析样本 %d（%.1f fps）\n识别帧 %d\n识别模式 %s\n替身视觉候选 %s\n识别状态 %s\n查克拉状态 %s\n替身倒计时 %s%s\n本次采集触发次数 %d\n运行 %.1f 秒\n实验识别，尚未 holdout 验收\n仅烟雾候选与单格查克拉下降融合后尝试触发\n仍可能把受击或技能遮挡误判为替身",
                    frameWidth, frameHeight, frames, fps, bridgedFrames, bridgeFps, recognitionFrames,
                    recognitionMode == null ? "EMPTY_PLACEHOLDER" : recognitionMode,
                    substitutionCandidate ? "有" : "无",
                    recognitionStatus == null ? "DISABLED" : recognitionStatus,
                    chakraStatus == null ? "RESET" : chakraStatus,
                    cooldownActive ? "运行中" : "未运行",
                    cooldownActive ? String.format(Locale.ROOT, "（%.1f 秒）", cooldownRemainingMs / 1000.0) : "",
                    substitutionStarts,
                    elapsedMs / 1000.0));
            startButton.setEnabled(false);
            stopButton.setEnabled(true);
        }
    };

    @Override
    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        projectionManager = (android.media.projection.MediaProjectionManager)
                getSystemService(MEDIA_PROJECTION_SERVICE);
        IntentFilter filter = new IntentFilter(CaptureService.ACTION_STATS);
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(statsReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(statsReceiver, filter);
        }
        buildUi();
        updateStatus.setText("尚未检查更新。");
    }

    private void buildUi() {
        var root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(32, 24, 32, 24);
        root.setGravity(Gravity.CENTER_VERTICAL);

        var title = new TextView(this);
        title.setText("火影屏幕采集诊断");
        title.setTextSize(24);
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));

        status = new TextView(this);
        status.setText("未开始。授权后将以低分辨率采样做实验性替身候选识别。\n识别尚未通过 holdout 验收，可能将受击或技能遮挡误判为替身。\n画面只在本机处理，不上传。");
        status.setTextSize(16);
        root.addView(status, new LinearLayout.LayoutParams(-1, -2));

        var buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        startButton = new Button(this);
        startButton.setText("开始采集");
        startButton.setOnClickListener(view -> requestCapture());
        buttons.addView(startButton, new LinearLayout.LayoutParams(0, -2, 1));
        stopButton = new Button(this);
        stopButton.setText("停止");
        stopButton.setEnabled(false);
        stopButton.setOnClickListener(view -> stopCapture("已停止采集。"));
        buttons.addView(stopButton, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(buttons, new LinearLayout.LayoutParams(-1, -2));

        updateStatus = new TextView(this);
        updateStatus.setTextSize(14);
        updateStatus.setPadding(0, 20, 0, 8);
        root.addView(updateStatus, new LinearLayout.LayoutParams(-1, -2));
        var updateButtons = new LinearLayout(this);
        updateButtons.setOrientation(LinearLayout.HORIZONTAL);
        updateButton = new Button(this);
        updateButton.setText("检查更新");
        updateButton.setOnClickListener(view -> checkUpdate());
        updateButtons.addView(updateButton, new LinearLayout.LayoutParams(0, -2, 1));
        releaseButton = new Button(this);
        releaseButton.setText("打开发布页");
        releaseButton.setEnabled(false);
        releaseButton.setOnClickListener(view -> openReleasePage());
        updateButtons.addView(releaseButton, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(updateButtons, new LinearLayout.LayoutParams(-1, -2));

        setContentView(root);
    }

    private UpdateChecker updateChecker;
    private String releaseUrl;

    private void checkUpdate() {
        updateButton.setEnabled(false);
        releaseButton.setEnabled(false);
        updateStatus.setText("正在检查更新…");
        if (updateChecker != null) updateChecker.close();
        updateChecker = new UpdateChecker(this);
        updateChecker.checkAndDownload(new UpdateChecker.Callback() {
            @Override public void onNoUpdate(String currentTag, String url) {
                runOnUiThread(() -> {
                    if (!isUiAvailable()) return;
                    updateButton.setEnabled(true);
                    releaseUrl = url;
                    releaseButton.setEnabled(url != null);
                    updateStatus.setText("当前已是最新版本 " + currentTag + "。");
                });
            }
            @Override public void onReady(UpdateChecker.UpdateInfo info, Uri apkUri) {
                runOnUiThread(() -> {
                    if (!isUiAvailable()) return;
                    updateButton.setEnabled(true);
                    releaseUrl = info.releaseUrl();
                    releaseButton.setEnabled(true);
                    updateStatus.setText("已下载 " + info.tag() + "，正在打开系统安装确认。");
                    try {
                        startActivity(UpdateChecker.installerIntent(MainActivity.this, apkUri));
                    } catch (RuntimeException error) {
                        updateStatus.setText("无法打开系统安装器，请从发布页手动安装。");
                    }
                });
            }
            @Override public void onFailure(String message, String url) {
                runOnUiThread(() -> {
                    if (!isUiAvailable()) return;
                    updateButton.setEnabled(true);
                    releaseUrl = url;
                    releaseButton.setEnabled(url != null);
                    updateStatus.setText("更新失败：" + message + (url == null ? "" : "，可打开发布页手动下载。"));
                });
            }
        });
    }

    private boolean isUiAvailable() {
        return !isFinishing() && (android.os.Build.VERSION.SDK_INT < 17 || !isDestroyed());
    }

    private void openReleasePage() {
        if (releaseUrl == null) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(releaseUrl)));
        } catch (RuntimeException error) {
            updateStatus.setText("无法打开发布页。");
        }
    }

    private void requestCapture() {
        if (startButton != null && !startButton.isEnabled()) return;
        startActivityForResult(projectionManager.createScreenCaptureIntent(), REQUEST_CAPTURE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_CAPTURE) return;
        if (resultCode != RESULT_OK || data == null) {
            status.setText("用户取消了屏幕采集授权。");
            return;
        }
        startCapture(resultCode, data);
    }

    private void startCapture(int resultCode, Intent data) {
        var metrics = new DisplayMetrics();
        Display display = getDisplay();
        if (display == null) {
            status.setText("无法读取当前屏幕尺寸。");
            startButton.setEnabled(true);
            stopButton.setEnabled(false);
            return;
        }
        display.getRealMetrics(metrics);
        frameWidth = metrics.widthPixels;
        frameHeight = metrics.heightPixels;
        Intent service = new Intent(this, CaptureService.class)
                .setAction(CaptureService.ACTION_START)
                .putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode)
                .putExtra(CaptureService.EXTRA_RESULT_DATA, data)
                .putExtra(CaptureService.EXTRA_WIDTH, frameWidth)
                .putExtra(CaptureService.EXTRA_HEIGHT, frameHeight)
                .putExtra(CaptureService.EXTRA_DENSITY, metrics.densityDpi);
        startForegroundService(service);
        startButton.setEnabled(false);
        stopButton.setEnabled(true);
        status.setText(String.format(Locale.ROOT, "采集中，等待帧……\n尺寸 %d×%d", frameWidth, frameHeight));
    }

    private void stopCapture(String message) {
        startForegroundService(new Intent(this, CaptureService.class)
                .setAction(CaptureService.ACTION_STOP));
        startButton.setEnabled(true);
        stopButton.setEnabled(false);
        if (message != null) status.setText(message);
    }

    @Override
    protected void onDestroy() {
        stopCapture(null);
        if (updateChecker != null) updateChecker.close();
        unregisterReceiver(statsReceiver);
        super.onDestroy();
    }
}
