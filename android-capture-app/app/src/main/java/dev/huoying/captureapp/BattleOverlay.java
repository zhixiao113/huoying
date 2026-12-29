package dev.huoying.captureapp;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.huoying.capture.CandidateCaptureSession.PlayerSide;

import java.util.function.Consumer;

/** Main-thread only. Only the small visible panel receives touches. */
final class BattleOverlay {
    private final WindowManager windows;
    private final WindowManager.LayoutParams params;
    private final LinearLayout panel;
    private final LinearLayout choices;
    private final TextView handle;
    private final TextView left;
    private final TextView right;
    private final float density;
    private final int slop;
    private final boolean auto;
    private final int reminderMs;
    private float downX, downY;
    private int startX, startY;
    private boolean dragging;
    private PlayerSide selected;

    @SuppressLint("ClickableViewAccessibility") // drag() delegates taps to the TextView's performClick.
    BattleOverlay(Context service, Consumer<PlayerSide> onPick, boolean auto, int reminderSeconds) {
        this.auto = auto;
        reminderMs = reminderSeconds * 1_000;
        Context context = service.createWindowContext(
                service.getSystemService(android.hardware.display.DisplayManager.class)
                        .getDisplay(android.view.Display.DEFAULT_DISPLAY),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
        windows = context.getSystemService(WindowManager.class);
        density = context.getResources().getDisplayMetrics().density;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(4), dp(2), dp(4), dp(2));
        panel.setBackground(shape(0xec101923, 13));
        panel.setElevation(dp(5));
        handle = label(context, auto ? "⠿  自动选边中 · 点此手选" : "⠿  选择我方血条位置", 40);
        handle.setTextColor(0xffffffff);
        handle.setOnClickListener(v -> choicesVisible(!expanded()));
        handle.setOnTouchListener(this::drag);
        panel.addView(handle);
        choices = new LinearLayout(context);
        left = label(context, "我方左边", 44);
        right = label(context, "我方右边", 44);
        left.setOnClickListener(v -> pick(PlayerSide.LEFT, onPick));
        right.setOnClickListener(v -> pick(PlayerSide.RIGHT, onPick));
        choices.addView(left, new LinearLayout.LayoutParams(0, -2, 1));
        choices.addView(right, new LinearLayout.LayoutParams(0, -2, 1));
        panel.addView(choices);
        if (auto) choices.setVisibility(View.GONE);
        params = new WindowManager.LayoutParams(dp(200), -2,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = Math.max(0, (windows.getCurrentWindowMetrics().getBounds().width() - params.width) / 2);
        params.y = dp(64);
        params.setTitle("火影阵营计时");
        panel.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> move(params.x, params.y));
        windows.addView(panel, params);
    }

    private int dp(int units) { return Math.round(density * units); }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(radius));
        background.setColor(color);
        return background;
    }

    private TextView label(Context context, String text, int height) {
        TextView v = new TextView(context);
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(dp(height));
        v.setTextSize(14);
        v.setTextColor(0xff8af2de);
        v.setText(text);
        return v;
    }

    private void pick(PlayerSide side, Consumer<PlayerSide> onPick) {
        onPick.accept(side);
        displaySide(side);
    }

    void displaySide(PlayerSide side) {
        selected = side;
        left.setBackground(shape(side == PlayerSide.LEFT ? 0xff22534f : 0, 9));
        right.setBackground(shape(side == PlayerSide.RIGHT ? 0xff22534f : 0, 9));
        choicesVisible(side == null && (!auto || expanded()));
        if (side == null) handle.setText(auto ? "⠿  自动选边中 · 点此手选" : "⠿  选择我方血条位置");
        else render(0, -1);
    }

    private boolean expanded() { return choices.getVisibility() == View.VISIBLE; }

    private void choicesVisible(boolean show) {
        choices.setVisibility(show ? View.VISIBLE : View.GONE);
        params.width = dp(show ? 200 : 176);
        windows.updateViewLayout(panel, params);
    }

    void render(long remaining, int slots) {
        if (selected == null) return;
        String side = selected == PlayerSide.LEFT ? "敌右" : "敌左";
        long tenths = (remaining + 99) / 100;
        String value;
        if (remaining > 0) {
            value = (slots == 0 ? "没豆 " : "") + (tenths / 10) + "." + (tenths % 10) + " 秒";
        } else {
            value = slots < 0 ? "准备中" : slots == 0 ? "没豆" : slots + "/4 格";
        }
        String text = "⠿  " + side + "  " + value + "  ▾";
        if (!text.contentEquals(handle.getText())) handle.setText(text);
        int color = remaining > 0 && remaining <= reminderMs ? 0xffffbf66 : 0xff8af2de;
        if (handle.getCurrentTextColor() != color) handle.setTextColor(color);
    }

    @SuppressLint("ClickableViewAccessibility")
    private boolean drag(View view, MotionEvent event) {
        int dx = Math.round(event.getRawX() - downX);
        int dy = Math.round(event.getRawY() - downY);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                downX = event.getRawX();
                downY = event.getRawY();
                startX = params.x;
                startY = params.y;
                dragging = false;
            }
            case MotionEvent.ACTION_MOVE -> {
                if (Math.abs(dx) > slop || Math.abs(dy) > slop) dragging = true;
                if (dragging) move(startX + dx, startY + dy);
            }
            case MotionEvent.ACTION_UP -> {
                if (!dragging) view.performClick();
            }
            case MotionEvent.ACTION_CANCEL -> dragging = false;
        }
        return true;
    }

    private void move(int x, int y) {
        if (!panel.isAttachedToWindow()) return;
        var bounds = windows.getCurrentWindowMetrics().getBounds();
        int nextX = Math.max(0, Math.min(x, bounds.width() - panel.getWidth()));
        int nextY = Math.max(0, Math.min(y, bounds.height() - panel.getHeight()));
        if (params.x == nextX && params.y == nextY) return;
        params.x = nextX;
        params.y = nextY;
        windows.updateViewLayout(panel, params);
    }

    void close() {
        if (panel.isAttachedToWindow()) windows.removeViewImmediate(panel);
    }
}
