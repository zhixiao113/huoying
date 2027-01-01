package dev.huoying.captureapp;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.Canvas;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.SystemClock;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import dev.huoying.capture.CandidateCaptureSession.NameBand;
import dev.huoying.capture.FighterLabel;
import dev.huoying.recognition.NinjaName;
import dev.huoying.recognition.NinjaCatalog;

import java.nio.ByteBuffer;
import java.util.concurrent.ForkJoinPool;
import java.util.zip.CRC32;

/** One small private bitmap in flight. Results belong to this bridge and one fighter only. */
final class FighterOcr implements AutoCloseable {
    private final AssetManager assets;
    FighterOcr(AssetManager assets) { this.assets = assets; }

    private TextRecognizer client;
    private boolean busy, closed;
    private long round, nextScan, candidateAt, candidateInk, readyAt;
    private NinjaName candidate, ready;

    synchronized NinjaName take(long now) {
        NinjaName result = ready;
        ready = null;
        return now - readyAt <= 250 ? result : null;
    }

    synchronized void scan(long fighterRound, NameBand band, ByteBuffer plane, int row, int pixel, long now) {
        if (fighterRound != round) {
            round = fighterRound;
            candidate = ready = null;
            nextScan = 0;
        }
        if (closed || busy || band == null || now < nextScan) return;
        nextScan = now + 600;
        Label input = crop(band, plane, row, pixel);
        Bitmap crop = input == null ? null : input.bitmap();
        if (crop == null) {
            candidate = null;
            return;
        }
        // Slow software emulators can take several seconds. Recheck the complete
        // foreground mask in a fresh frame before accepting an old result.
        if (candidate != null && now - candidateAt <= 12000 && candidateInk == input.inkId()) {
            ready = candidate;
            readyAt = now;
            crop.recycle();
            return;
        }
        busy = true;
        ForkJoinPool.commonPool().execute(() -> recognize(fighterRound, now, input));
    }

    private void recognize(long fighterRound, long now, Label input) {
        Bitmap crop = input.bitmap();
        try {
            // OCR variants can disagree on different characters of a clear
            // label. Check every cell, including the version, off the capture thread.
            NinjaName full = input.geometry().matchFullLabel(NinjaCatalog.production().names(),
                    (base, version) -> input.matches(base, version, assets));
            if (full != null) {
                crop.recycle();
                finish(fighterRound, now, input.inkId(), full);
                return;
            }
            recognizeText(fighterRound, now, input);
        } catch (RuntimeException unavailable) {
            crop.recycle();
            finish(fighterRound, now, 0, null);
        }
    }

    private synchronized void recognizeText(long fighterRound, long now, Label input) {
        Bitmap crop = input.bitmap();
        if (closed || round != fighterRound) {
            crop.recycle();
            busy = false;
            return;
        }
        if (client == null) client = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
        client.process(InputImage.fromBitmap(crop, 0)).addOnCompleteListener(ForkJoinPool.commonPool(), task -> {
            NinjaName name = null;
            try {
                if (task.isSuccessful() && !isClosed()) name = input.parse(task.getResult(), assets);
            } finally {
                crop.recycle();
                finish(fighterRound, now, input.inkId(), name);
            }
        });
    }

    private synchronized void finish(long fighterRound, long at, long inkId, NinjaName name) {
        busy = false;
        long now = SystemClock.elapsedRealtime();
        if (closed || fighterRound != round || now - at > 12000) return;
        if (name != null && name.equals(candidate) && at - candidateAt <= 3000 && now - at <= 2000) {
            ready = name;
            readyAt = now;
        }
        candidate = name;
        candidateAt = at;
        candidateInk = inkId;
    }

    record Label(Bitmap bitmap, FighterLabel geometry, long inkId) {
        NinjaName parse(Text result, AssetManager assets) {
            String[] rows = new String[3];
            for (var block : result.getTextBlocks()) {
                for (var line : block.getLines()) {
                    Rect box = line.getBoundingBox();
                    if (box == null) continue;
                    int row = box.centerY() * 3 / bitmap.getHeight();
                    if (row < 0 || row >= rows.length) continue;
                    rows[row] = rows[row] == null ? line.getText() : "";
                }
            }
            var exact = geometry.consensus(rows);
            if (exact != null) return exact;
            return geometry.obstructed(rows, NinjaCatalog.production().names(), base -> matches(base, "", assets));
        }

        // A template without OCR support must pass stricter tests in both halves.
        // Use the original proportions in the first OCR image, never the nickname.
        private boolean matches(String base, String version, AssetManager assets) {
            int h = geometry.height(), pitch = Math.round(h * 0.85f), pad = h/3;
            boolean full = !version.isEmpty();
            String letters = base + version;
            int bracket = (geometry.width() - pitch * letters.length()) / 2;
            if (pitch * letters.length() > geometry.width() || full && bracket < 1) return false;
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            try {
                paint.setTypeface(Typeface.createFromAsset(assets, "arena-reference.otf"));
            } catch (RuntimeException missingFont) {
                return false;
            }
            paint.setTextSize(pitch);
            paint.setStyle(Paint.Style.FILL_AND_STROKE);
            paint.setStrokeWidth(h/22f);
            Bitmap tile = Bitmap.createBitmap(pitch,h,Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(tile);
            int[] reference = new int[pitch*h], actual = new int[4*pitch*h];
            double total = 0;
            try {
                for (int i = 0; i < letters.length(); i++) {
                    tile.eraseColor(0);
                    canvas.drawText(letters,i,i+1,0,h*0.85f,paint);
                    tile.getPixels(reference,0,pitch,0,0,pitch,h);
                    int x = pad + i*pitch + (i < base.length() ? 0 : bracket);
                    bitmap.getPixels(actual,0,2*pitch,2*x,2*pad,2*pitch,2*h);
                    double score = overlap(reference,actual,pitch,h);
                    if (score < (full ? 0.63 : 0.35)) return false;
                    total += score;
                    if (full && i+1 == base.length()) {
                        // A visually similar name must not borrow confidence from the version.
                        if (total < 0.72 * base.length()) return false;
                        total = 0;
                    }
                }
                return total >= (full ? 0.70 * version.length() : 0.60 * base.length());
            } finally {
                tile.recycle();
            }
        }

        // Dice similarity across small alignment shifts. The OCR tile is double size.
        private static double overlap(int[] ref, int[] image, int w, int h) {
            int count = 0, best = 0, shift = Math.max(1,h/12);
            for (int k = 0; k < ref.length; k++) {
                if (ref[k] < 0) count++;
                if ((image[k/w*4*w + k%w*2]&255) <= 100) count++;
            }
            if (count == 0) return 0;
            for (int dy = -shift; dy <= shift; dy++) {
                for (int dx = -shift; dx <= shift; dx++) {
                    int shared = 0;
                    for (int y = Math.max(0,-dy); y < Math.min(h,h-dy); y++) {
                        for (int x = Math.max(0,-dx); x < Math.min(w,w-dx); x++) {
                            if (ref[y*w+x] < 0 && (image[(y+dy)*4*w+2*(x+dx)]&255) <= 100) shared++;
                        }
                    }
                    best = Math.max(best,shared);
                }
            }
            return 2.0*best/count;
        }
    }

    static Label crop(NameBand band, ByteBuffer plane, int row, int pixel) {
        int w = band.width(), h = band.height();
        int[] ink = new int[w*h];
        for (int y = 0; y < h; y++) {
            int offset = plane.position() + (band.top()+y)*row + band.left()*pixel;
            for (int x = 0; x < w; x++, offset += pixel) {
                int r = plane.get(offset)&255, g = plane.get(offset+1)&255, b = plane.get(offset+2)&255;
                int min = Math.min(r, Math.min(g,b));
                int grey = Math.max(r, Math.max(g,b))-min > 52 ? 255 : 255-min;
                ink[y*w+x] = 0xff000000 | grey * 0x10101;
            }
        }
        var span = FighterLabel.locate(ink, w, h, band.enemyLeft());
        if (span == null) return null;
        int start = span.start(), length = span.label().width(), pad = h/3;
        int boundary = start + length;
        CRC32 mask = new CRC32();
        mask.update(h);
        mask.update(span.label().version() ? 2 : 0);
        for (int y = 0; y < h; y++) {
            for (int x = start; x < boundary; x++) mask.update((ink[y*w+x]&255) <= 100 ? 1 : 0);
        }
        Bitmap image = Bitmap.createBitmap(length+2*pad,h+2*pad,Bitmap.Config.ARGB_8888);
        image.eraseColor(0xffffffff);
        image.setPixels(ink,start,w,pad,pad,length,h);
        Bitmap batch = variants(image);
        image.recycle();
        return new Label(batch, span.label(), mask.getValue());
    }

    // Read three renditions in a single offline request. Repeating an identical image
    // can reproduce the same wrong character on every frame.
    private static Bitmap variants(Bitmap image) {
        int w = image.getWidth()*2, h = image.getHeight()*2;
        int wide = Math.round(w * 1.21f);
        Bitmap batch = Bitmap.createBitmap(wide, h*3, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(batch);
        canvas.drawColor(0xffffffff);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        canvas.drawBitmap(image,null,new Rect(0,0,w,h),paint);
        canvas.drawBitmap(image,null,new Rect(0,h,wide,h*2),paint);
        paint.setColorFilter(new ColorMatrixColorFilter(new float[]{
                2,0,0,0,-95, 0,2,0,0,-95, 0,0,2,0,-95, 0,0,0,1,0}));
        canvas.drawBitmap(image,null,new Rect(0,h*2,wide,h*3),paint);
        return batch;
    }

    private synchronized boolean isClosed() { return closed; }

    @Override public synchronized void close() {
        closed = true;
        candidate = ready = null;
        if (client != null) {
            client.close();
            client = null;
        }
    }
}
