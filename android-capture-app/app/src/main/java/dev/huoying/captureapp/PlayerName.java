package dev.huoying.captureapp;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;

import dev.huoying.capture.VersusNameMatcher;

import java.util.ArrayList;
import java.util.Locale;

/** Render only the supplied nickname. Keep common Han glyphs independent of the phone theme. */
final class PlayerName {
    private PlayerName() {}

    static String normalize(String name) {
        if (name == null) return "";
        String trimmed = name.replaceAll("^[\\s\\p{Z}\\p{Cf}]+|[\\s\\p{Z}\\p{Cf}]+$", "");
        return trimmed.matches("[\\s\\p{Z}\\p{C}\\p{M}\\u2800\\u3164\\uFFA0]*") ? "" : trimmed;
    }

    static VersusNameMatcher matcher(AssetManager assets, String name) {
        name = normalize(name);
        if (name.isEmpty()) return null;
        Typeface reference = Typeface.createFromAsset(assets, "arena-reference.otf");
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextLocale(Locale.SIMPLIFIED_CHINESE);
        paint.setTextSize(40);
        paint.setColor(Color.WHITE);
        paint.setStyle(Paint.Style.FILL_AND_STROKE);
        paint.setStrokeWidth(2);
        Bitmap tile = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(tile);
        int[] pixels = new int[64 * 64];
        boolean[] ink = new boolean[pixels.length];
        var letters = new ArrayList<VersusNameMatcher.Glyph>();
        for (int i = 0; i < name.length();) {
            int end = name.offsetByCodePoints(i, 1);
            String letter = name.substring(i, end);
            int code = name.codePointAt(i);
            i = end;
            paint.setTypeface(code >= 0x4e00 && code <= 0x9fff ? reference : Typeface.DEFAULT);
            float advance = paint.measureText(letter);
            if (!paint.hasGlyph(letter) || advance <= 0) return null;
            tile.eraseColor(Color.TRANSPARENT);
            canvas.drawText(letter, 6, 46, paint);
            tile.getPixels(pixels, 0, 64, 0, 0, 64, 64);
            for (int k = 0; k < pixels.length; k++) ink[k] = Color.alpha(pixels[k]) >= 128;
            letters.add(new VersusNameMatcher.Glyph(advance, ink, 64, 64));
        }
        return new VersusNameMatcher(letters);
    }
}
