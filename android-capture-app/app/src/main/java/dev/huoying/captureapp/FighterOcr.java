package dev.huoying.captureapp;

import android.graphics.Bitmap;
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

import java.nio.ByteBuffer;
import java.util.zip.CRC32;

/** One small private bitmap in flight. Results belong to this bridge and one fighter only. */
final class FighterOcr implements AutoCloseable {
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
        try {
            if (client == null) client = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
            busy = true;
            client.process(InputImage.fromBitmap(crop, 0)).addOnCompleteListener(task -> {
                NinjaName name = null;
                try {
                    if (task.isSuccessful() && !isClosed()) name = input.parse(task.getResult());
                } finally {
                    crop.recycle();
                    finish(fighterRound, now, input.inkId(), name);
                }
            });
        } catch (RuntimeException unavailable) {
            crop.recycle();
            finish(fighterRound, now, 0, null);
        }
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
        NinjaName parse(Text result) {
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
            return geometry.consensus(rows);
        }
    }

    static Label crop(NameBand band, ByteBuffer plane, int row, int pixel) {
        int w = band.width(), h = band.height();
        int[] ink = new int[w*h], columns = new int[w];
        for (int y = 0; y < h; y++) {
            int offset = plane.position() + (band.top()+y)*row + band.left()*pixel;
            for (int x = 0; x < w; x++, offset += pixel) {
                int r = plane.get(offset)&255, g = plane.get(offset+1)&255, b = plane.get(offset+2)&255;
                int min = Math.min(r, Math.min(g,b));
                int grey = Math.max(r, Math.max(g,b))-min > 52 ? 255 : 255-min;
                ink[y*w+x] = 0xff000000 | grey * 0x10101;
                if (grey <= 100) columns[x]++;
            }
        }
        int first = -1, last = -1;
        // Scan from the portrait. Ignore the portrait's rim outside the label.
        for (int i = h/3; i < w; i++) {
            int x = band.enemyLeft() ? i : w-1-i;
            if (columns[x] >= Math.max(1,h/20)) {
                if (first < 0) first = i;
                last = i;
            } else if (last >= 0 && i-last > h*3/5) break;
        }
        if (first < 0 || first > h*2 || last-first < h || last >= w-2) return null;
        int start = band.enemyLeft() ? first : w-1-last;
        int end = band.enemyLeft() ? last+1 : w-first;
        int boundary = -1, marks = 0;
        for (int x = start; x < end;) {
            if (columns[x] < Math.max(1,h/20)) { x++; continue; }
            int from = x;
            while (x < end && columns[x] >= Math.max(1,h/20)) x++;
            if (!opening(ink, w, h, from, x)) {
                if (boundary < 0 && x-from >= 3 && x-from <= h/4) {
                    int high = 0;
                    for (int k = from; k < x; k++) high = Math.max(high, columns[k]);
                    if (high > h*0.61) marks++;
                }
                continue;
            }
            if (boundary >= 0) return null;
            boundary = from;
        }
        if (boundary < 0 || marks != 0 && marks != 2) return null;
        if (boundary-start < h || end-boundary < h/2) return null;
        // A sliver of the portrait can precede the first character.
        int next = start;
        while (next < boundary && columns[next] > 0) next++;
        if (next-start < h/4 && next+h/3 < boundary && columns[next+h/3] == 0) {
            while (next < boundary && columns[next] == 0) next++;
            start = next;
        }
        int length = boundary-start, pad = h/3;
        if (length < h) return null;
        CRC32 mask = new CRC32();
        mask.update(h);
        mask.update(marks);
        for (int y = 0; y < h; y++) {
            for (int x = start; x < boundary; x++) mask.update((ink[y*w+x]&255) <= 100 ? 1 : 0);
        }
        Bitmap image = Bitmap.createBitmap(length+2*pad,h+2*pad,Bitmap.Config.ARGB_8888);
        image.eraseColor(0xffffffff);
        image.setPixels(ink,start,w,pad,pad,length,h);
        Bitmap batch = variants(image);
        image.recycle();
        return new Label(batch, new FighterLabel(marks == 2, length, h), mask.getValue());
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

    // Both tips curve right. Square brackets have a broad cap instead.
    private static boolean opening(int[] ink, int w, int h, int from, int end) {
        if (end-from < 3 || end-from > h/4) return false;
        int top = h, bottom = -1, max = 0;
        int[] centers = new int[h], counts = new int[h];
        for (int y = 0; y < h; y++) {
            for (int x = from; x < end; x++) {
                if ((ink[y*w+x] & 255) <= 100) {
                    counts[y]++;
                    centers[y] += 10*(x-from);
                }
            }
            if (counts[y] == 0) continue;
            centers[y] /= counts[y];
            max = Math.max(max, counts[y]);
            top = Math.min(y,top);
            bottom = y;
        }
        if (bottom-top < h*0.56) return false;
        int mid = (bottom+top)/2;
        for (int y = top; y <= bottom; y++) if (counts[y] == 0) return false;
        return max <= counts[mid]+Math.max(1,h/24)
                && centers[top+1]-centers[mid] >= h/5 && centers[bottom-1]-centers[mid] >= h/5;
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
