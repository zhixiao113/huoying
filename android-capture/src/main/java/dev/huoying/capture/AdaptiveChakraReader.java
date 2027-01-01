package dev.huoying.capture;

import dev.huoying.capture.CandidateChakraAnalyzer.ColorRules;
import dev.huoying.capture.CandidateChakraAnalyzer.Roi;
import dev.huoying.capture.CandidateChakraAnalyzer.Slot;
import dev.huoying.recognition.ChakraObservation;

import java.nio.ByteBuffer;

/** Session-local HUD tracker. Only geometry and one sparse scan line survive a search. */
final class AdaptiveChakraReader {
    private static final int SEARCH_INTERVAL_MS = 200;
    // Longer than the coordinator's 250 ms sample window. A layout
    // change must never turn the last value from the old layout into a drop.
    private static final int LOST_MS = 350;
    private static final int CONFIRM_FRAMES = 3;
    private final int width;
    private final int height;
    private final boolean mirrored;
    private final ColorRules colors = ColorRules.initial();
    private final Roi preset;
    private final CandidateChakraAnalyzer primary;
    private final CandidateChakraAnalyzer[] battleRows;
    private final CandidateChakraAnalyzer replay;
    private final CandidateChakraAnalyzer replayLower, replayInset;
    private boolean trackingBattle;
    private CandidateChakraAnalyzer active;
    private Roi location;
    private CandidateChakraAnalyzer probe;
    private int confirmations;
    private long lastGoodMs = -1;
    private long nextSearchMs;
    private long lastProbeMs;
    private final int step;
    private final int[] brightness;
    private final Slot[] slots;

    AdaptiveChakraReader(int width, int height) {
        this(width, height, false);
    }

    AdaptiveChakraReader(int width, int height, boolean mirrored) {
        this.width = width;
        this.height = height;
        this.mirrored = mirrored;
        // A PC recording can have the same aspect ratio as a phone. Never
        // select its HUD coordinates just from the display dimensions.
        // The phone's left row is lower. Sample it from right to left so both
        // layouts use the same empty-then-lit validation without copying a frame.
        preset = mirrored ? new Roi(1 - 242.0 / 1280, 74.0 / 575, 16.0 / 1280, 0.0038, 0.010)
                : Roi.initial();
        primary = new CandidateChakraAnalyzer(preset, colors);
        // Live battles place both rows at the same height. The left portrait
        // shifts the row a few pixels, so sample the middle of that range.
        battleRows = battleRows();
        // The in-game replay moves both rows up, and moves the left row outwards.
        replay = new CandidateChakraAnalyzer(new Roi((mirrored ? 2670-420 : 2236) / 2670.0,
                103.0 / 1200, 34.0 / 2670, 0.0038, 0.010), colors);
        replayLower = new CandidateChakraAnalyzer(new Roi(replay.roi().firstCenterX() + (mirrored ? 5 : -5)/2670.0,
                114.0 / 1200, 34.0 / 2670, 0.0038, 0.010), colors);
        replayInset = new CandidateChakraAnalyzer(new Roi(replay.roi().firstCenterX() + (mirrored ? 10 : -10)/2670.0,
                114.0 / 1200, 34.0 / 2670, 0.0038, 0.010), colors);
        active = primary;
        location = preset;
        step = Math.max(1, (int) Math.round(height / 480.0));
        brightness = new int[width / step + 1];
        slots = new Slot[brightness.length];
    }

    Roi location() {
        return location;
    }

    private CandidateChakraAnalyzer[] battleRows() {
        // On a 16:9 arena the pitch still scales with game height. Scaling
        // it by screen width samples the seams and misses the outer diamond.
        if (BattleViewport.standardAspect(width, height)) {
            double pitch = 34.0 / 1200 * height / width;
            double[] offsets = {0, -0.12, 0.12};
            var rows = new CandidateChakraAnalyzer[offsets.length];
            for (int i = 0; i < rows.length; i++) {
                double x = 0.8425 + offsets[i] * pitch;
                rows[i] = new CandidateChakraAnalyzer(new Roi(x, 139.0 / 1200, pitch, 0.3 * pitch, 0.010), colors);
            }
            return rows;
        }
        int[] offsets = {0, -4, 4};
        // Follow small vertical HUD movement using the diamonds themselves.
        int[] shifts = {0, 7, -7, 14, -14, 21, -21, 25, -25};
        var rows = new CandidateChakraAnalyzer[offsets.length * shifts.length];
        int index = 0;
        for (int dy : shifts) {
            for (int dx : offsets) {
                double first = (mirrored ? 2670 - 447 : 2221) + dx;
                var roi = new Roi(first / 2670, (138+dy) / 1200.0, 34.0 / 2670, 0.0038, 0.010);
                rows[index++] = new CandidateChakraAnalyzer(roi, colors);
            }
        }
        return rows;
    }

    int firstSlotX() {
        int x = (int) Math.round(location.firstCenterX() * width);
        return mirrored ? width - x : x;
    }

    ChakraObservation read(ByteBuffer source, int rowStride, int pixelStride, long now) {
        // A confirmed replay row may shake downward. Prefer it to transient
        // highlights at the live battle coordinates while its diamonds are visible.
        boolean checkingReplay = !trackingBattle && active == replay && now - lastGoodMs <= 1000;
        if (checkingReplay) {
            var reading = replay.read(source, width, height, rowStride, pixelStride, now, 1, mirrored);
            if (reading == null || reading.fillRatio() == 0
                    && !replay.hasEmptyPrefix(source, width, height, rowStride, pixelStride, mirrored)) {
                reading = replayLower.read(source, width, height, rowStride, pixelStride, now, 1, mirrored);
                if (reading == null) {
                    reading = replayInset.read(source, width, height, rowStride, pixelStride, now, 1, mirrored);
                }
                if (reading == null) {
                    reading = replay.readFlare(source, width, height, rowStride, pixelStride, now, mirrored);
                }
            }
            if (reading != null) {
                probe = null;
                location = replay.roi();
                lastGoodMs = now;
                return reading;
            }
        }
        // Recheck the battle row even if an earlier search is still reading
        // portrait highlights. Never compare counts across a change of layout.
        boolean partial = false;
        for (var row : battleRows) {
            var reading = row.read(source, width, height, rowStride, pixelStride, now, 1, mirrored);
            if (reading != null && reading.fillRatio() == 1
                    && !row.hasBrightCores(source, width, height, rowStride, pixelStride, mirrored)) continue;
            if (reading == null || reading.fillRatio() == 0) {
                if (!row.hasEmptyPrefix(source, width, height, rowStride, pixelStride, mirrored)) continue;
                if (reading == null) {
                    partial = true;
                    continue;
                }
            }
            if (!trackingBattle && lastGoodMs >= 0 && now - lastGoodMs <= LOST_MS) return null;
            if (active == replay && reading.fillRatio() == 1
                    && !row.uniformFullRow(source, width, height, rowStride, pixelStride, mirrored)) continue;
            trackingBattle = true;
            location = row.roi();
            lastGoodMs = now;
            probe = null;
            return reading;
        }
        if (trackingBattle && BattleViewport.standardAspect(width, height) && now - lastGoodMs <= LOST_MS) {
            var flare = battleRows[0].readFlare(source, width, height, rowStride, pixelStride, now, mirrored);
            if (flare != null) return flare;
        }
        if (partial) {
            probe = null;
            return null;
        }
        if (trackingBattle && now - lastGoodMs <= LOST_MS) return null;
        trackingBattle = false;
        var result = checkingReplay ? null : active.read(source, width, height, rowStride, pixelStride, now, 1, mirrored);
        if (result != null) {
            location = active.roi();
            lastGoodMs = now;
            probe = null;
            return result;
        }
        if (width <= height || (lastGoodMs >= 0 && now - lastGoodMs <= LOST_MS)) return null;

        // A paused match only probes every 200 ms. Keep location confirmation
        // possible at that cadence without extending the drop comparison window.
        if (probe != null && now - lastProbeMs > 250) probe = null;
        if (probe == null) {
            if (now < nextSearchMs) return null;
            nextSearchMs = now + SEARCH_INTERVAL_MS;
            // A previously shifted layout may have returned to the normal position.
            if (active != primary && primary.read(source, width, height, rowStride, pixelStride, now, 1, mirrored) != null) {
                probe = primary;
            } else if (replay.read(source, width, height, rowStride, pixelStride, now, 1, mirrored) != null) {
                probe = replay;
            } else {
                var found = search(source, rowStride, pixelStride);
                if (found == null) return null;
                probe = new CandidateChakraAnalyzer(found, colors);
            }
            confirmations = 0;
        }
        var reading = probe.read(source, width, height, rowStride, pixelStride, now, 1, mirrored);
        if (reading == null) {
            probe = null;
            return null;
        }
        lastProbeMs = now;
        if (++confirmations < CONFIRM_FRAMES) return null;
        location = probe.roi();
        active = probe;
        probe = null;
        lastGoodMs = now;
        return reading;
    }

    private Roi search(ByteBuffer source, int rowStride, int pixelStride) {
        // Restrict the search to the opponent's side. Pitch is relative to height
        // so that a centered, letterboxed replay can use the same geometry.
        int left = (int) (width * 0.69) / step;
        int right = (int) (width * 0.95) / step;
        int minPitch = Math.max(4, (int) Math.round(height * 0.022 / step));
        int maxPitch = (int) Math.round(height * 0.035 / step);
        int bestScore = 0;
        Roi best = null;
        for (int y = (int) (height * 0.065); y < height * 0.16; y += step) {
            int row = source.position() + y * rowStride;
            for (int x = left; x <= right; x++) {
                int column = mirrored ? width - 1 - x * step : x * step;
                int offset = row + column * pixelStride;
                int r = source.get(offset) & 255;
                int g = source.get(offset + 1) & 255;
                int b = source.get(offset + 2) & 255;
                brightness[x] = (r + g + b + 3 * Math.max(r, Math.max(g, b))) / 6;
                slots[x] = colors.classify(r, g, b);
            }
            for (int end = right - 1; end >= left + 3 * minPitch + 1; end--) {
                if (slots[end] != Slot.LIT) continue;
                for (int pitch = minPitch; pitch <= maxPitch; pitch++) {
                    int start = end - 3 * pitch;
                    if (start <= left) break;
                    int score = score(start, pitch);
                    if (score <= bestScore) continue;
                    int spacing = pitch * step;
                    var candidate = new Roi((double) (start * step) / width, (double) y / height,
                            (double) spacing / width, 0.30 * spacing / width, 0.35 * spacing / height);
                    // A single scan line is insufficient: validate all four full patches.
                    var reader = new CandidateChakraAnalyzer(candidate, colors);
                    var patch = reader.read(source, width, height, rowStride, pixelStride, 0, 1, mirrored);
                    if (patch == null) continue;
                    if (patch.fillRatio() == 1 && !reader.uniformFullRow(
                            source, width, height, rowStride, pixelStride, mirrored)) continue;
                    // A row across the tip of a diamond may look bright while
                    // the surrounding patch is mostly dark. Keep searching.
                    int lit = 0;
                    for (int i = 0; i < 4; i++) {
                        if (slots[start + pitch * i] == Slot.LIT) lit++;
                    }
                    if (patch.fillRatio() * 4 == lit) {
                        best = candidate;
                        bestScore = score;
                    }
                }
            }
        }
        return best;
    }

    private int score(int start, int pitch) {
        int score = 0;
        boolean lit = false;
        for (int i = 0; i < 4; i++) {
            int x = start + i * pitch;
            Slot slot = slots[x];
            if (slot == Slot.UNKNOWN || (lit && slot == Slot.EMPTY)
                    || slots[x - 1] != slot || slots[x + 1] != slot) return 0;
            lit |= slot == Slot.LIT;
            // Require periodic contrast at all three gaps, including mixed rows.
            if (i == 3) break;
            int gap = brightness[x + pitch / 2];
            int contrast = Math.abs(brightness[x] - gap);
            int nextContrast = Math.abs(brightness[x + pitch] - gap);
            if (contrast < 18 || nextContrast < 18) return 0;
            if (slot == Slot.LIT && brightness[x] < gap + 35) return 0;
            score += contrast + nextContrast;
        }
        return score;
    }
}
