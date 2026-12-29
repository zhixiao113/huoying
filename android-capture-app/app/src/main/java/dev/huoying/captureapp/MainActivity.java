package dev.huoying.captureapp;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.provider.Settings;
import android.content.Context;
import android.content.Intent;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.net.Uri;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.ScrollView;
import android.widget.Switch;
import android.view.View;

import dev.huoying.capture.CandidateCaptureSession;
import dev.huoying.capture.CandidateCaptureSession.PlayerSide;
import dev.huoying.capture.CooldownReminder;

import java.util.Locale;

/** Shared capture actions for the Arena home and developer diagnostics. */
public final class MainActivity extends Activity {
    private static final int REQUEST_CAPTURE = 1001;

    private InkHome home;
    private TextView status;
    private EditText playerName;
    private Button startButton;
    private Button stopButton;
    private Button updateButton;
    private Button releaseButton;
    private Button overlayButton;
    private Switch showOverlay;
    private Button reminderButton;
    private int reminderSeconds;
    private static final String PREF_OVERLAY = "showOverlay";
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
            frameWidth = intent.getIntExtra(CaptureService.EXTRA_WIDTH, frameWidth);
            frameHeight = intent.getIntExtra(CaptureService.EXTRA_HEIGHT, frameHeight);
            long frames = intent.getLongExtra(CaptureService.EXTRA_FRAMES, 0);
            long analyzed = intent.getLongExtra(CaptureService.EXTRA_BRIDGED_FRAMES, 0);
            long hud = intent.getLongExtra(CaptureService.EXTRA_HUD_FRAMES, 0);
            long longest = intent.getLongExtra(CaptureService.EXTRA_LONGEST_HUD_RUN, 0);
            String location = hud == 0 ? "尚未定位" : String.format(Locale.ROOT,
                    "最近首格 (%d, %d)    间距 %d px",
                    intent.getIntExtra(CaptureService.EXTRA_HUD_X, 0),
                    intent.getIntExtra(CaptureService.EXTRA_HUD_Y, 0),
                    intent.getIntExtra(CaptureService.EXTRA_HUD_SPACING, 0));
            int slots = intent.getIntExtra(CaptureService.EXTRA_LAST_SLOTS, -1);
            long drops = intent.getLongExtra(CaptureService.EXTRA_SINGLE_DROPS, 0);
            int to = intent.getIntExtra(CaptureService.EXTRA_LAST_DROP_TO, -1);
            String lastDrop = to < 0 ? "无" : (to + 1) + " → " + to + " 格";
            long skips = intent.getLongExtra(CaptureService.EXTRA_COOLDOWN_SKIPS, 0);
            long rejected = intent.getLongExtra(CaptureService.EXTRA_TIME_REJECTIONS, 0);
            long starts = intent.getLongExtra(CaptureService.EXTRA_SUBSTITUTION_STARTS, 0);
            long remaining = intent.getLongExtra(CaptureService.EXTRA_COOLDOWN_REMAINING_MS, 0);
            String timer = !running ? "已停止" : intent.getBooleanExtra(CaptureService.EXTRA_DEFEATED, false)
                    ? "准备中" : remaining > 0
                    ? String.format(Locale.ROOT, "%.1f 秒", Math.ceil(remaining / 100.0) / 10.0)
                    : starts > 0 ? "已结束" : "等待触发";
            String state = message != null ? message : running ? "采集中" : "已停止";
            String side = intent.getStringExtra(CaptureService.EXTRA_PLAYER_SIDE);
            boolean picked = side != null && !side.isEmpty();
            if (running && !picked) timer = "等待对战";
            if (picked) state += PlayerSide.LEFT.name().equals(side) ? " · 我左，敌右" : " · 我右，敌左";
            String matchStatus = intent.getStringExtra(CaptureService.EXTRA_MATCH_STATUS);
            status.setText(String.format(Locale.ROOT,
                    "%s  ·  %.1f 秒\n选边  %s\n采集尺寸 %d×%d\n"
                    + "%s触发 %d 次    替身倒计时 %s\n"
                    + "查克拉有效 %d 帧    最近 %s\n"
                    + "单格下降 %d 次    最长连续 %d 帧\n%s\n"
                    + "最近掉格 %s    冷却内跳过 %d 次\n时间异常 %d 次\n"
                    + "采集 %d 帧 (%.1f fps)\n分析 %d 帧 (%.1f fps)\n%s",
                    state, intent.getLongExtra(CaptureService.EXTRA_ELAPSED_MS, 0) / 1000.0,
                    matchStatus == null ? "" : matchStatus, frameWidth, frameHeight,
                    !picked && hud > 0 ? "上一局" : "本阵营", starts, timer, hud,
                    slots < 0 ? "未读到" : slots + "/4 格",
                    drops, longest, location, lastDrop, skips, rejected, frames, intent.getDoubleExtra(CaptureService.EXTRA_FPS, 0),
                    analyzed, intent.getDoubleExtra(CaptureService.EXTRA_BRIDGE_FPS, 0),
                    !picked ? (running ? "正在匹配加载页或对战血条上方的昵称。" : "") : diagnosis(longest, rejected, starts)));
            if (home != null) {
                home.render(running, side, slots, remaining);
                if (message != null) home.message(message);
            }
            playerName.setEnabled(!running);
            showOverlay.setEnabled(!running);
            if (reminderButton != null) reminderButton.setEnabled(!running);
            startButton.setEnabled(!running);
            stopButton.setEnabled(running);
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
        reminderSeconds = getPreferences(MODE_PRIVATE).getInt(
                CaptureService.EXTRA_REMINDER_SECONDS, CooldownReminder.DEFAULT_SECONDS);
        if ("arena".equals(BuildConfig.BUILD_TYPE)) {
            buildArena();
        } else {
            buildUi();
            updateStatus.setText("尚未检查更新。");
        }
        bindControls();
    }

    @Override protected void onResume() {
        super.onResume();
        updateOverlaySetting();
    }

    private void updateOverlaySetting() {
        if (home != null) home.describeOverlay(showOverlay.isChecked());
        else showOverlay.setText(showOverlay.isChecked() ? R.string.overlay_on : R.string.overlay_off);
        overlayButton.setVisibility(showOverlay.isChecked() ? View.VISIBLE : View.GONE);
        overlayButton.setText(Settings.canDrawOverlays(this) ? R.string.overlay_allowed : R.string.overlay_missing);
    }

    @Override protected void onPause() {
        super.onPause();
        if (home != null) saveInlineReminder();
        getPreferences(MODE_PRIVATE).edit().putString("playerName", nickname()).apply();
    }

    private String nickname() {
        return PlayerName.normalize(playerName.getText().toString());
    }

    private boolean requireNickname() {
        if (!nickname().isEmpty()) return true;
        playerName.setError(getString(R.string.name_required));
        playerName.requestFocus();
        return false;
    }

    private void showReminderDialog() {
        var row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        var prefix = new TextView(this);
        prefix.setText(R.string.reminder_prefix);
        prefix.setTextSize(17);
        row.addView(prefix);
        var input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setContentDescription(getString(R.string.reminder_input));
        input.setGravity(Gravity.CENTER);
        input.setEms(3);
        input.setTextSize(22);
        input.setText(String.format(Locale.ROOT, "%d", reminderSeconds));
        input.setSelectAllOnFocus(true);
        row.addView(input);
        var suffix = new TextView(this);
        suffix.setText(R.string.reminder_suffix);
        suffix.setTextSize(17);
        row.addView(suffix);

        var dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.reminder_title)
                .setMessage(R.string.reminder_range)
                .setView(row)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.reminder_save, null)
                .create();
        dialog.setOnShowListener(ignored -> {
            Button save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            save.setOnClickListener(v -> {
                String value = input.getText().toString();
                int seconds = value.matches("[0-9]{1,2}") ? Integer.parseInt(value) : -1;
                if (seconds < 0 || seconds > CooldownReminder.MAX_SECONDS) {
                    input.setError(getString(R.string.reminder_invalid));
                    input.selectAll();
                    return;
                }
                saveSeconds(seconds);
                reminderButton.setText(getString(R.string.reminder_button, reminderSeconds));
                dialog.dismiss();
            });
            input.setOnEditorActionListener((view, action, event) -> {
                if (action != EditorInfo.IME_ACTION_DONE) return false;
                save.performClick();
                return true;
            });
            input.requestFocus();
            input.selectAll();
        });
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
    }

    private static String diagnosis(long longest, long rejected, long starts) {
        if (rejected > 0) return "有识别帧或事件因时间异常被拒绝。";
        if (starts > 0) return "已记录替身触发，切回本页后保留累计次数。";
        if (longest == 0) return "未读到对手四格，请确认共享整个屏幕并进入战斗。";
        if (longest < 10) return "四格读数断续，尚未连续读到 10 帧。请检查对手血条下方是否被遮挡。";
        return "已读到对手查克拉，等待稳定下降一格。";
    }

    private void saveSeconds(int value) {
        if (value == reminderSeconds) return;
        reminderSeconds = value;
        getPreferences(MODE_PRIVATE).edit().putInt(CaptureService.EXTRA_REMINDER_SECONDS, value).apply();
    }

    private boolean saveInlineReminder() {
        int seconds = home.readSeconds();
        if (seconds < 0) return false;
        saveSeconds(seconds);
        return true;
    }

    private void buildArena() {
        setContentView(R.layout.ink_home);
        playerName = findViewById(R.id.player_name);
        showOverlay = findViewById(R.id.overlay);
        status = findViewById(R.id.status);
        startButton = findViewById(R.id.start);
        stopButton = findViewById(R.id.stop);
        overlayButton = findViewById(R.id.overlay_settings);
        updateButton = findViewById(R.id.update);
        updateStatus = findViewById(R.id.update_status);
        releaseButton = findViewById(R.id.release);
        home = new InkHome(this, reminderSeconds, this::saveInlineReminder);
        findViewById(R.id.vibrate).setOnClickListener(v -> home.message(getString(VibrationAlert.pulse(this)
                ? R.string.vibration_sent : R.string.vibration_failed)));
        findViewById(R.id.sound).setOnClickListener(v -> openSettings(Settings.ACTION_SOUND_SETTINGS, false));
    }

    private void bindControls() {
        playerName.setText(getPreferences(MODE_PRIVATE).getString("playerName", ""));
        showOverlay.setChecked(getPreferences(MODE_PRIVATE).getBoolean(PREF_OVERLAY, true));
        showOverlay.setOnCheckedChangeListener((button, checked) -> {
            if (checked && !requireNickname()) {
                button.setChecked(false);
                return;
            }
            getPreferences(MODE_PRIVATE).edit().putBoolean(PREF_OVERLAY, checked).apply();
            updateOverlaySetting();
        });
        startButton.setOnClickListener(view -> requestCapture());
        stopButton.setEnabled(false);
        stopButton.setOnClickListener(view -> stopCapture("已停止采集。"));
        overlayButton.setOnClickListener(v -> {
            if (requireNickname()) openSettings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true);
        });
        updateButton.setOnClickListener(view -> checkUpdate());
        releaseUrl = UpdateChecker.RELEASE_PAGE;
        releaseButton.setOnClickListener(view -> openReleasePage());
    }

    private void buildUi() {
        var root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        float density = getResources().getDisplayMetrics().density;
        int margin = (int) (16 * density);
        root.setPadding(margin, margin, margin, margin);
        root.setGravity(Gravity.TOP);

        var title = new TextView(this);
        title.setText(getString(R.string.diagnostic_title, CandidateCaptureSession.SAMPLE_MS));
        title.setTextSize(19);
        title.setTextColor(0xff8af2de);
        title.setPadding(0, 0, 0, margin / 2);
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));

        var buildIdentity = new TextView(this);
        buildIdentity.setText(getString(R.string.build_identity,
                BuildConfig.APPLICATION_ID, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE));
        buildIdentity.setTextSize(12);
        root.addView(buildIdentity, new LinearLayout.LayoutParams(-1, -2));

        var label = new TextView(this);
        label.setText("游戏用户名");
        label.setTextColor(0xff8af2de);
        label.setPadding(0, margin, 0, 0);
        root.addView(label);
        playerName = new EditText(this);
        playerName.setId(android.view.View.generateViewId());
        label.setLabelFor(playerName.getId());
        playerName.setSingleLine(true);
        playerName.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(24)});
        playerName.setHint("必填，输入游戏昵称自动选边");
        playerName.setTextSize(16);
        root.addView(playerName, new LinearLayout.LayoutParams(-1, -2));
        var fontHint = new TextView(this);
        fontHint.setText(R.string.name_font_hint);
        fontHint.setTextSize(13);
        fontHint.setPadding(0, 0, 0, margin / 2);
        root.addView(fontHint);

        showOverlay = new Switch(this);
        showOverlay.setTextSize(15);
        showOverlay.setMinHeight(Math.round(48 * density));
        root.addView(showOverlay, new LinearLayout.LayoutParams(-1, -2));
        reminderButton = new Button(this);
        reminderButton.setText(getString(R.string.reminder_button, reminderSeconds));
        reminderButton.setOnClickListener(v -> showReminderDialog());
        root.addView(reminderButton, new LinearLayout.LayoutParams(-1, -2));
        // Focusing the whole form can scroll its title off screen on short displays.
        title.setFocusableInTouchMode(true);
        title.requestFocus();

        status = new TextView(this);
        status.setText(R.string.capture_instructions);
        status.setTextSize(15);
        status.setPadding(0, margin, 0, margin);
        root.addView(status, new LinearLayout.LayoutParams(-1, -2));

        var buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        startButton = new Button(this);
        startButton.setText("开始采集");
        buttons.addView(startButton, new LinearLayout.LayoutParams(0, -2, 1));
        stopButton = new Button(this);
        stopButton.setText("停止");
        buttons.addView(stopButton, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(buttons, new LinearLayout.LayoutParams(-1, -2));

        var notice = new TextView(this);
        notice.setText(R.string.single_drop_notice);
        notice.setTextSize(13);
        notice.setPadding(0, margin, 0, margin);
        root.addView(notice);

        var tools = new LinearLayout(this);
        overlayButton = new Button(this);
        root.addView(overlayButton, new LinearLayout.LayoutParams(-1, -2));
        var vibrationHint = new TextView(this);
        vibrationHint.setText(R.string.vibration_hint);
        vibrationHint.setTextSize(13);
        var test = new Button(this);
        test.setText(R.string.try_vibration);
        test.setOnClickListener(v -> vibrationHint.setText(VibrationAlert.pulse(this)
                ? R.string.vibration_sent : R.string.vibration_failed));
        tools.addView(test, new LinearLayout.LayoutParams(0, -2, 1));
        var sound = new Button(this);
        sound.setText(R.string.sound_settings);
        sound.setOnClickListener(v -> openSettings(Settings.ACTION_SOUND_SETTINGS, false));
        tools.addView(sound, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(tools);
        root.addView(vibrationHint);

        updateStatus = new TextView(this);
        updateStatus.setTextSize(14);
        updateStatus.setPadding(0, 20, 0, 8);
        root.addView(updateStatus, new LinearLayout.LayoutParams(-1, -2));
        var updateButtons = new LinearLayout(this);
        updateButtons.setOrientation(LinearLayout.HORIZONTAL);
        updateButton = new Button(this);
        updateButton.setText("检查更新");
        updateButtons.addView(updateButton, new LinearLayout.LayoutParams(0, -2, 1));
        releaseButton = new Button(this);
        releaseButton.setText("打开发布页");
        updateButtons.addView(releaseButton, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(updateButtons, new LinearLayout.LayoutParams(-1, -2));

        var scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.addView(root);
        setContentView(scroll);
    }

    private UpdateChecker updateChecker;
    private String releaseUrl;

    private void checkUpdate() {
        updateButton.setEnabled(false);
        releaseButton.setEnabled(false);
        updateStatus.setVisibility(View.VISIBLE);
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
                    updateStatus.setText(getString(R.string.update_current, currentTag));
                });
            }
            @Override public void onReady(UpdateChecker.UpdateInfo info, Uri apkUri) {
                runOnUiThread(() -> {
                    if (!isUiAvailable()) return;
                    updateButton.setEnabled(true);
                    releaseUrl = info.releaseUrl();
                    releaseButton.setEnabled(true);
                    updateStatus.setText("已下载并校验 " + info.tag() + "。");
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("发现新版本 " + info.tag())
                            .setMessage("已验证安装包签名和完整性。首次更新时，请按系统提示允许安装此来源的应用。")
                            .setNegativeButton("稍后", null)
                            .setPositiveButton("安装更新", (dialog, which) -> {
                                try {
                                    startActivity(UpdateChecker.installerIntent(MainActivity.this, apkUri));
                                } catch (RuntimeException error) {
                                    updateStatus.setText("无法打开系统安装器，请从发布页手动安装。");
                                }
                            }).show();
                });
            }
            @Override public void onFailure(String message, String url) {
                runOnUiThread(() -> {
                    if (!isUiAvailable()) return;
                    updateButton.setEnabled(true);
                    releaseUrl = url;
                    releaseButton.setEnabled(url != null);
                    updateStatus.setText(getString(url == null ? R.string.update_failed
                            : R.string.update_failed_with_link, message));
                });
            }
        });
    }

    private boolean isUiAvailable() {
        return !isFinishing() && !isDestroyed();
    }

    private void openReleasePage() {
        if (releaseUrl == null) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(releaseUrl)));
        } catch (RuntimeException error) {
            updateStatus.setText("无法打开发布页。");
        }
    }

    private void openSettings(String action, boolean app) {
        Intent settings = new Intent(action);
        if (app) settings.setData(Uri.parse("package:" + getPackageName()));
        try {
            startActivity(settings);
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private void requestCapture() {
        if (startButton != null && !startButton.isEnabled()) return;
        if (!requireNickname()) return;
        if (home != null) {
            if (!saveInlineReminder()) {
                home.focusSeconds();
                return;
            }
            home.clearInput();
        }
        if (!showOverlay.isChecked() && PlayerName.matcher(getAssets(), nickname()) == null) {
            playerName.setError("昵称含无法比对的字符，请开启悬浮窗后手选阵营");
            playerName.requestFocus();
            return;
        }
        playerName.clearFocus();
        if (showOverlay.isChecked() && !Settings.canDrawOverlays(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("开启悬浮窗需要授权")
                    .setMessage("允许显示在其他应用上层，或关闭悬浮窗，仅靠震动提醒。两种模式都会自动选边。")
                    .setPositiveButton("去授权", (d, w) -> openSettings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true))
                    .setNegativeButton("仅震动", (d, w) -> {
                        showOverlay.setChecked(false);
                        requestCapture();
                    })
                    .show();
            return;
        }
        startActivityForResult(projectionManager.createScreenCaptureIntent(), REQUEST_CAPTURE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_CAPTURE) return;
        if (resultCode != RESULT_OK || data == null) {
            reportStatus("用户取消了屏幕采集授权。");
            return;
        }
        startCapture(resultCode, data);
    }

    private void startCapture(int resultCode, Intent data) {
        var metrics = new DisplayMetrics();
        Display display = getDisplay();
        if (display == null) {
            reportStatus("无法读取当前屏幕尺寸。");
            startButton.setEnabled(true);
            stopButton.setEnabled(false);
            return;
        }
        display.getRealMetrics(metrics);
        // Allocate the projection once in game orientation, even when consent
        // is granted from the portrait launcher. Portrait frames are letterboxed.
        frameWidth = Math.max(metrics.widthPixels, metrics.heightPixels);
        frameHeight = Math.min(metrics.widthPixels, metrics.heightPixels);
        Intent service = new Intent(this, CaptureService.class)
                .setAction(CaptureService.ACTION_START)
                .putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode)
                .putExtra(CaptureService.EXTRA_RESULT_DATA, data)
                .putExtra(CaptureService.EXTRA_WIDTH, frameWidth)
                .putExtra(CaptureService.EXTRA_HEIGHT, frameHeight)
                .putExtra(CaptureService.EXTRA_DENSITY, metrics.densityDpi);
        if (!requireNickname()) return;
        service.putExtra(CaptureService.EXTRA_SHOW_OVERLAY, showOverlay.isChecked());
        service.putExtra(CaptureService.EXTRA_REMINDER_SECONDS, reminderSeconds);
        service.putExtra(CaptureService.EXTRA_PLAYER_NAME, nickname());
        startForegroundService(service);
        if (home != null) home.render(true, null, -1, 0);
        playerName.setEnabled(false);
        showOverlay.setEnabled(false);
        if (reminderButton != null) reminderButton.setEnabled(false);
        startButton.setEnabled(false);
        stopButton.setEnabled(true);
        status.setText(String.format(Locale.ROOT, "采集中，等待帧……\n尺寸 %d×%d", frameWidth, frameHeight));
    }

    private void stopCapture(String message) {
        playerName.setEnabled(true);
        showOverlay.setEnabled(true);
        if (reminderButton != null) reminderButton.setEnabled(true);
        startForegroundService(new Intent(this, CaptureService.class)
                .setAction(CaptureService.ACTION_STOP));
        startButton.setEnabled(true);
        stopButton.setEnabled(false);
        if (home != null) home.render(false, null, -1, 0);
        if (message != null) reportStatus(message);
    }

    private void reportStatus(String message) {
        status.setText(message);
        if (home != null) home.message(message);
    }

    @Override
    protected void onDestroy() {
        if (isFinishing() && stopButton.isEnabled()) stopCapture(null);
        if (updateChecker != null) updateChecker.close();
        unregisterReceiver(statsReceiver);
        super.onDestroy();
    }
}
