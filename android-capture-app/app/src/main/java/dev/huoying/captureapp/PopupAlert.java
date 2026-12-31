package dev.huoying.captureapp;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.hardware.input.InputManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Display;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.TextView;

/** A separate, touch-through alert, even when the timer is docked. Main thread only. */
final class PopupAlert {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable dismiss = this::cancel;
    private WindowManager windows;
    private TextView label;
    private long deadline;

    boolean show(Context owner, long target, long remaining) {
        cancel();
        if (!Settings.canDrawOverlays(owner)) return false;
        Context context = owner.createWindowContext(owner.getSystemService(DisplayManager.class)
                .getDisplay(Display.DEFAULT_DISPLAY), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
        windows = context.getSystemService(WindowManager.class);
        var params = new WindowManager.LayoutParams(-2, -2,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.CENTER;
        params.alpha = Math.min(0.78f, owner.getSystemService(InputManager.class).getMaximumObscuringOpacityForTouch());
        params.setTitle("替身提醒");
        int unit = Math.round(8*context.getResources().getDisplayMetrics().density);
        int height = windows.getCurrentWindowMetrics().getBounds().height();
        // Leave room for the default 44 dp panel plus half the alert and a small gap.
        int panelTop = Math.max(unit * 8, height / 5);
        params.y = Math.min(0, Math.max(-height / 6, panelTop + 9 * unit - height / 2));
        var shape = new GradientDrawable();
        shape.setColor(0xff081625);
        shape.setCornerRadius(2*unit);
        shape.setStroke(Math.max(1,unit/6), 0xffffce74);
        var view = new TextView(context);
        view.setText(remaining <= 0 ? context.getString(R.string.popup_ready)
                : context.getString(R.string.popup_soon, (remaining+999)/1000));
        view.setTextColor(0xffffdd85);
        view.setTextSize(19);
        view.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        view.setBackground(shape);
        view.setPadding(3*unit, unit, 3*unit, unit);
        try {
            windows.addView(view, params);
        } catch (WindowManager.BadTokenException | SecurityException denied) {
            return false;
        }
        label = view;
        deadline = target;
        handler.postDelayed(dismiss, remaining > 0 ? Math.min(900,remaining) : 900);
        return true;
    }

    void keepOnly(long activeDeadline) {
        if (deadline != activeDeadline) cancel();
    }

    void cancel() {
        if (label == null) return;
        handler.removeCallbacks(dismiss);
        windows.removeViewImmediate(label);
        label = null;
        deadline = 0;
    }
}
