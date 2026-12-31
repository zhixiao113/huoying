package dev.huoying.captureapp;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.Rect;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import dev.huoying.capture.LineupNames;
import dev.huoying.capture.LineupStrip.Sheet;
import dev.huoying.recognition.NinjaCatalog;

import java.util.Arrays;
import java.util.concurrent.ForkJoinPool;
import java.util.function.Consumer;

/** One offline request for all six cards. Never retains a projection image or player nickname. */
final class LineupOcr {
    private static final LineupNames NAMES = new LineupNames(NinjaCatalog.production());

    private LineupOcr() {}

    static void read(AssetManager assets, Sheet sheet, Consumer<LineupNames.Match[]> callback) {
        Bitmap image = Bitmap.createBitmap(sheet.pixels(), Sheet.WIDTH, Sheet.ROW * 12, Bitmap.Config.ARGB_8888);
        try {
            var client = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
            try {
                client.process(InputImage.fromBitmap(image, 0)).addOnCompleteListener(ForkJoinPool.commonPool(), task -> {
                    LineupNames.Match[] result = null;
                    try {
                        if (task.isSuccessful()) result = parse(task.getResult(), assets, sheet);
                    } catch (RuntimeException unavailable) {
                        // A failed reference font or OCR result must not interrupt the timer.
                        result = null;
                    } finally {
                        image.recycle();
                        client.close();
                        callback.accept(result);
                    }
                });
            } catch (RuntimeException failed) {
                client.close();
                throw failed;
            }
        } catch (RuntimeException unavailable) {
            image.recycle();
            callback.accept(null);
        }
    }

    private static boolean verifies(AssetManager assets, Sheet sheet, int field, String label) {
        var reference = PlayerName.matcher(assets, label);
        return reference != null && reference.cardScore(sheet, field) >= 0.65;
    }

    private static LineupNames.Match[] parse(Text text, AssetManager assets, Sheet sheet) {
        String[] rows = new String[12];
        Arrays.fill(rows, "");
        for (Text.TextBlock block : text.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                Rect box = line.getBoundingBox();
                if (box == null) continue;
                int i = box.centerY()/Sheet.ROW;
                if (i < 0 || i >= rows.length) continue;
                rows[i] += line.getText().strip();
            }
        }
        var matches = new LineupNames.Match[6];
        for (int i = 0; i < 6; i++) {
            int field = 2*i;
            matches[i] = NAMES.match(rows[field], rows[field+1], sheet.versions()[i],
                    label -> verifies(assets, sheet, field, label),
                    label -> verifies(assets, sheet, field+1, label));
        }
        return matches;
    }
}
