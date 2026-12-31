package dev.huoying.captureapp;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.huoying.capture.CandidateCaptureSession.PlayerSide;

import java.util.List;
import java.util.function.Consumer;

/** Main-thread only. Only the small visible panel receives touches. */
@SuppressLint("RtlHardcoded") // Drag coordinates and screen edges are physical, independent of locale.
final class BattleOverlay {
    private enum Edge { NONE, LEFT, RIGHT }
    private static final int ARROW_WIDTH_DP = 16;
    private static final int ARROW_HEIGHT_DP = 40;

    private final WindowManager windows;
    private final WindowManager.LayoutParams params;
    private final FrameLayout root;
    private final LinearLayout panel;
    private final LinearLayout strip;
    private final TextView arrow;
    private final TextView countdown;
    private final LinearLayout choices;
    private final TextView handle;
    private final TextView lineup;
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
    private Edge edge = Edge.NONE;
    private int panelWidth;
    private long remainingMs;
    private int lastSlots = -1;
    private String lastStatus = "定位中";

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
        root = new FrameLayout(context);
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
        lineup = label(context, "等待开局阵容", 0);
        lineup.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        lineup.setGravity(Gravity.START);
        lineup.setPadding(dp(8), dp(3), dp(4), dp(6));
        lineup.setVisibility(auto ? View.GONE : View.VISIBLE);
        panel.addView(lineup);
        if (auto) choices.setVisibility(View.GONE);
        root.addView(panel, -1, -2);

        strip = new LinearLayout(context);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        strip.setVisibility(View.GONE);
        arrow = label(context, "", ARROW_HEIGHT_DP);
        arrow.setTextDirection(View.TEXT_DIRECTION_LTR);
        arrow.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        arrow.setTextColor(0xffffffff);
        arrow.setShadowLayer(dp(2), 0, 0, 0xff000000);
        arrow.setContentDescription("展开悬浮窗");
        // Reserve only the small handle for inward drags on gesture-navigation devices.
        arrow.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) ->
                v.setSystemGestureExclusionRects(List.of(new Rect(0, 0, r - l, b - t))));
        arrow.setOnClickListener(v -> restore(0));
        arrow.setOnTouchListener(this::drag);
        strip.addView(arrow, dp(ARROW_WIDTH_DP), -2);
        countdown = label(context, "", 0);
        countdown.setTextSize(16);
        countdown.setSingleLine();
        countdown.setShadowLayer(dp(2), 0, 0, 0xff000000);
        countdown.setPadding(dp(2), 0, dp(2), 0);
        strip.addView(countdown, -2, -2);
        root.addView(strip, -2, -2);

        panelWidth = dp(200);
        params = new WindowManager.LayoutParams(panelWidth, -2,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.x = Math.max(0, (windows.getCurrentWindowMetrics().getBounds().width() - params.width) / 2);
        // Keep the initial panel below the game's central clock, including on low-density displays.
        params.y = Math.max(dp(64), windows.getCurrentWindowMetrics().getBounds().height() / 5);
        params.setTitle("火影阵营计时");
        root.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> move(params.x, params.y));
        windows.addView(root, params);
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
        if (side == null) {
            handle.setText(auto ? "⠿  自动选边中 · 点此手选" : "⠿  选择我方血条位置");
            handle.setTextColor(0xffffffff);
        }
        render(0, -1, "定位中");
    }

    boolean expanded() { return choices.getVisibility() == View.VISIBLE && edge == Edge.NONE; }

    void displayLineup(String text) {
        if (!text.contentEquals(lineup.getText())) lineup.setText(text);
    }

    private void choicesVisible(boolean show) {
        choices.setVisibility(show ? View.VISIBLE : View.GONE);
        lineup.setVisibility(show ? View.VISIBLE : View.GONE);
        panelWidth = dp(show ? 200 : 176);
        if (edge == Edge.NONE) {
            params.width = panelWidth;
            windows.updateViewLayout(root, params);
        }
    }

    void render(long remaining, int slots, String status) {
        remainingMs = remaining;
        lastSlots = slots;
        lastStatus = status;
        long tenths = (remaining + 99) / 100;
        String seconds = remaining > 0 ? (tenths / 10) + "." + (tenths % 10) : "";
        int color = remaining > 0 && remaining <= reminderMs ? 0xffffbf66 : 0xff8af2de;
        if (edge != Edge.NONE) {
            countdown.setVisibility(selected != null && remaining > 0 ? View.VISIBLE : View.GONE);
            if (!seconds.contentEquals(countdown.getText())) countdown.setText(seconds);
            if (countdown.getCurrentTextColor() != color) countdown.setTextColor(color);
            return;
        }
        if (selected == null) return;
        String side = selected == PlayerSide.LEFT ? "敌右" : "敌左";
        String value;
        if (remaining > 0) {
            value = (slots == 0 ? "没豆 " : "") + seconds + " 秒";
        } else {
            value = slots < 0 ? status : slots == 0 ? "没豆" : slots + "/4 格";
        }
        String text = "⠿  " + side + "  " + value + "  ▾";
        if (!text.contentEquals(handle.getText())) handle.setText(text);
        if (handle.getCurrentTextColor() != color) handle.setTextColor(color);
    }

    private void dock(Edge side) {
        edge = side;
        boolean onLeft = side == Edge.LEFT;
        panel.setVisibility(View.GONE);
        strip.setVisibility(View.VISIBLE);
        strip.setLayoutDirection(onLeft ? View.LAYOUT_DIRECTION_LTR : View.LAYOUT_DIRECTION_RTL);
        arrow.setText(onLeft ? ">" : "<");
        // Anchor the arrow itself while the number appears, shrinks and disappears.
        params.gravity = Gravity.TOP | (onLeft ? Gravity.LEFT : Gravity.RIGHT);
        params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        params.width = WindowManager.LayoutParams.WRAP_CONTENT;
        params.x = 0;
        params.y = arrowY(windows.getCurrentWindowMetrics(), params.y);
        render(remainingMs, lastSlots, lastStatus);
        windows.updateViewLayout(root, params);
    }

    private void restore(int dx) {
        int maxX = maxPanelX(windows.getCurrentWindowMetrics());
        int x = edge == Edge.LEFT ? dx : maxX + dx;
        edge = Edge.NONE;
        strip.setVisibility(View.GONE);
        panel.setVisibility(View.VISIBLE);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
        params.width = panelWidth;
        params.x = Math.max(0, Math.min(x, maxX));
        render(remainingMs, lastSlots, lastStatus);
        windows.updateViewLayout(root, params);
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
                if (!dragging) break;
                if (edge != Edge.NONE && (edge == Edge.LEFT ? dx : -dx) > slop) {
                    startX = edge == Edge.LEFT ? 0 : maxPanelX(windows.getCurrentWindowMetrics());
                    restore(dx);
                }
                move(startX + dx, startY + dy);
            }
            case MotionEvent.ACTION_UP -> {
                if (!dragging) view.performClick();
                else if (edge == Edge.NONE) {
                    if (params.x <= dp(6)) dock(Edge.LEFT);
                    else if (params.x >= maxPanelX(windows.getCurrentWindowMetrics()) - dp(6)) dock(Edge.RIGHT);
                }
            }
            case MotionEvent.ACTION_CANCEL -> dragging = false;
        }
        return true;
    }

    private int maxPanelX(WindowMetrics metrics) {
        var insets = metrics.getWindowInsets().getInsets(
                params.getFitInsetsTypes() | android.view.WindowInsets.Type.displayCutout());
        return Math.max(0, metrics.getBounds().width() - insets.left - insets.right - panelWidth);
    }

    // Avoid the camera hole without reserving its whole column in landscape.
    private int arrowY(WindowMetrics metrics, int y) {
        var insets = metrics.getWindowInsets().getInsets(params.getFitInsetsTypes());
        int height = dp(ARROW_HEIGHT_DP);
        int maxY = metrics.getBounds().height() - insets.top - insets.bottom - height;
        y = Math.max(0, Math.min(y, maxY));
        var cutout = metrics.getWindowInsets().getDisplayCutout();
        if (cutout == null) return y;
        int x = edge == Edge.LEFT ? insets.left
                : metrics.getBounds().width() - insets.right - dp(ARROW_WIDTH_DP);
        int top = y + insets.top;
        for (Rect hole : cutout.getBoundingRects()) {
            if (hole.intersects(x, top, x + dp(ARROW_WIDTH_DP), top + height)) {
                int above = hole.top - height - insets.top;
                int below = hole.bottom - insets.top;
                return above >= 0 && (below > maxY || y - above < below - y) ? above : below;
            }
        }
        return y;
    }

    private void move(int x, int y) {
        if (!root.isAttachedToWindow()) return;
        var metrics = windows.getCurrentWindowMetrics();
        int nextX = edge == Edge.NONE ? Math.max(0, Math.min(x, maxPanelX(metrics))) : 0;
        int nextY = edge == Edge.NONE
                ? Math.max(0, Math.min(y, metrics.getBounds().height() - root.getHeight()))
                : arrowY(metrics, y);
        if (params.x == nextX && params.y == nextY) return;
        params.x = nextX;
        params.y = nextY;
        windows.updateViewLayout(root, params);
    }

    void close() {
        if (root.isAttachedToWindow()) windows.removeViewImmediate(root);
    }
}
