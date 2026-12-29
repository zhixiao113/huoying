package dev.huoying.captureapp;

import android.app.Activity;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.huoying.capture.CandidateCaptureSession.PlayerSide;
import dev.huoying.capture.CooldownReminder;

import java.util.Locale;

/** Compact Arena status and inline controls. The capture service owns all timing. */
final class InkHome {
    private final TextView battleState;
    private final TextView timer;
    private final TextView heading;
    private final TextView overlayNote;
    private final LinearLayout slots;
    private final TextView feedback;
    private final View start;
    private final View stop;
    private final EditText seconds;
    private final EditText player;
    private final TextView hint;
    private boolean capturing;

    InkHome(Activity activity, int initialSeconds, Runnable saveReminder) {
        battleState = activity.findViewById(R.id.battle_state);
        timer = activity.findViewById(R.id.timer);
        heading = activity.findViewById(R.id.prep_title);
        overlayNote = activity.findViewById(R.id.overlay_note);
        slots = activity.findViewById(R.id.slots);
        feedback = activity.findViewById(R.id.feedback);
        start = activity.findViewById(R.id.start);
        stop = activity.findViewById(R.id.stop);
        seconds = activity.findViewById(R.id.seconds);
        player = activity.findViewById(R.id.player_name);
        hint = activity.findViewById(R.id.reminder_range);
        // Keep the focused input and its range visible above the numeric keyboard.
        activity.getWindow().setDecorFitsSystemWindows(false);
        View content = activity.findViewById(android.R.id.content);
        content.setOnApplyWindowInsetsListener((v, insets) -> {
            var safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                    | WindowInsets.Type.ime());
            v.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });

        TextView version = activity.findViewById(R.id.version);
        version.setText(activity.getString(R.string.ink_version, BuildConfig.VERSION_NAME));
        TextView identity = activity.findViewById(R.id.identity);
        identity.setText(activity.getString(R.string.build_identity,
                BuildConfig.APPLICATION_ID, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE));
        TextView toggle = activity.findViewById(R.id.details_toggle);
        View details = activity.findViewById(R.id.details);
        toggle.setOnClickListener(v -> {
            boolean expand = details.getVisibility() != View.VISIBLE;
            details.setVisibility(expand ? View.VISIBLE : View.GONE);
            toggle.setText(expand ? R.string.ink_collapse : R.string.ink_expand);
            if (expand) details.post(() -> details.requestRectangleOnScreen(
                    new android.graphics.Rect(0, 0, details.getWidth(), details.getHeight())));
        });

        seconds.setText(String.format(Locale.ROOT, "%d", initialSeconds));
        seconds.setOnFocusChangeListener((v, focused) -> {
            if (focused) hint.setVisibility(View.VISIBLE);
            else saveReminder.run();
        });
        seconds.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            if (readSeconds() < 0) return true;
            clearInput();
            return true;
        });
        render(false, null, -1, 0);
    }

    void clearInput() {
        player.clearFocus();
        seconds.clearFocus();
        player.getContext().getSystemService(InputMethodManager.class)
                .hideSoftInputFromWindow(player.getWindowToken(), 0);
    }

    int readSeconds() {
        String value = seconds.getText().toString();
        int number = value.matches("[0-9]{1,2}") ? Integer.parseInt(value) : -1;
        if (number < 0 || number > CooldownReminder.MAX_SECONDS) {
            hint.setText(R.string.reminder_invalid);
            hint.setVisibility(View.VISIBLE);
            return -1;
        }
        hint.setText(R.string.reminder_range);
        hint.setVisibility(seconds.hasFocus() ? View.VISIBLE : View.GONE);
        return number;
    }

    void focusSeconds() {
        seconds.requestFocus();
        seconds.selectAll();
    }

    void describeOverlay(boolean enabled) {
        overlayNote.setText(enabled ? R.string.ink_overlay_on : R.string.ink_overlay_off);
    }

    void message(CharSequence text) {
        feedback.setText(text);
        feedback.setVisibility(text == null ? View.GONE : View.VISIBLE);
    }

    void render(boolean running, String side, int count, long remaining) {
        boolean selected = running && side != null && !side.isEmpty();
        battleState.setText(!selected ? R.string.ink_wait
                : PlayerSide.LEFT.name().equals(side) ? R.string.ink_right : R.string.ink_left);
        timer.setText(!running ? Integer.toString(CooldownReminder.MAX_SECONDS)
                : !selected ? "—" : String.format(Locale.ROOT, "%.1f", Math.ceil(remaining / 100.0) / 10.0));
        slots.setContentDescription(selected && count >= 0
                ? slots.getContext().getString(R.string.ink_slots, count) : null);
        for (int i = 0; i < slots.getChildCount(); i++) {
            slots.getChildAt(i).setAlpha(!running || (selected && i < count) ? 1f : 0.18f);
        }
        if (capturing != running) {
            capturing = running;
            seconds.setEnabled(!running);
            start.setVisibility(running ? View.GONE : View.VISIBLE);
            stop.setVisibility(running ? View.VISIBLE : View.GONE);
            heading.setText(running ? R.string.ink_running_title : R.string.ink_ready);
            message(running ? feedback.getContext().getString(R.string.ink_running) : null);
        }
    }
}
