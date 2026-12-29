package dev.huoying.captureapp;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.VibratorManager;

final class VibrationAlert {
    private VibrationAlert() {}

    static boolean pulse(Context context) {
        try {
            var manager = context.getSystemService(VibratorManager.class);
            if (manager == null) return false;
            var motor = manager.getDefaultVibrator();
            if (!motor.hasVibrator()) return false;
            var pulse = VibrationEffect.createOneShot(220, VibrationEffect.DEFAULT_AMPLITUDE);
            if (Build.VERSION.SDK_INT >= 33) {
                motor.vibrate(pulse, new VibrationAttributes.Builder()
                        .setUsage(VibrationAttributes.USAGE_NOTIFICATION).build());
            } else {
                motor.vibrate(pulse, new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION).build());
            }
            return true;
        } catch (SecurityException denied) {
            return false;
        }
    }
}
