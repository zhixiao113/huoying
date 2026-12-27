"""Compare visual-only and fused cooldowns using real frame times and the Java core."""
from __future__ import annotations

import argparse
import math
import os
import subprocess
from pathlib import Path

from extract_huoying_candidates import (
    CandidateRow, DropTracker, cv2, estimate_chakra_ratio, np, write_csv,
)

ROOT = Path(__file__).resolve().parents[1]


def smoke_evidence(frame):
    """Find a compact, low-saturation smoke patch in a 320 x 180 replay thumbnail."""
    hsv = cv2.cvtColor(frame[26:164], cv2.COLOR_BGR2HSV)
    mask = cv2.inRange(hsv, (0, 0, 192), (179, 35, 255))
    white_fraction = cv2.countNonZero(mask) / mask.size
    if white_fraction > 0.40:
        return None, True
    # Thin lightning and damage numerals can join an otherwise compact cloud.
    # Avoid splitting ordinary skill effects into cloud-sized pieces on quiet frames.
    if white_fraction > 0.12:
        kernel = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (13, 13))
        mask = cv2.morphologyEx(mask, cv2.MORPH_OPEN, kernel)
    _, labels, stats, centers = cv2.connectedComponentsWithStats(mask)
    best = None
    largest = 0
    for i, (x, y, w, h, area) in enumerate(stats[1:], 1):
        if not 900 <= area <= 4400 or area <= largest:
            continue
        # Airborne smoke can be clipped by the top HUD. Exclude the side
        # portraits and require a dense visible half instead of a thin streak.
        clipped = y == 0 and 80 <= centers[i, 0] <= 240 and 24 <= h <= 40 and 1.85 < w / h <= 3
        if y == 0 and not 80 <= centers[i, 0] <= 240:
            continue  # HUD portraits and edge flashes
        if not (clipped or 0.55 <= w / h <= 1.85) or area < 0.38 * w * h:
            continue
        region = labels[y:y+h, x:x+w] == i
        values = hsv[y:y+h, x:x+w, 2][region]
        median = np.median(values)
        spread = values.std()
        # Blown highlights can hide the usual gray interior. Only keep
        # compact, nearly circular highlights or a clipped top edge.
        bright = (clipped or 0.8 <= w / h <= 1.25) and area >= 1100 and area >= 0.5 * w * h
        if (222 <= median <= 248 and spread <= 16) or (bright and median > 248 and spread <= 10):
            best, largest = centers[i], area
    return best, False


def signals(samples):
    """Keep HUD changes stable for two frames and reject jumps between bright regions."""
    tracker = DropTracker()
    previous_center = previous_time = None
    blocked_until = -1
    for t, ratio, thumbnail in samples:
        if previous_time is not None and t - previous_time > 250:
            tracker = DropTracker()
            previous_center = None
        center, flash = smoke_evidence(thumbnail)
        if flash:
            blocked_until = t + 250
        if t <= blocked_until:
            center = ratio = None
        tracker.observe(ratio)
        high = center is not None and (previous_center is None or math.dist(previous_center, center) < 32)
        previous_time, previous_center = t, center
        fill = "" if tracker.baseline is None else str(tracker.baseline)
        yield f"{t},{int(high)},{fill}\n"


def read_video(path, sample_ms=33):
    if sample_ms < 1:
        raise ValueError("sample-ms must be at least 1")
    capture = cv2.VideoCapture(str(path))
    try:
        if not capture.isOpened():
            raise ValueError("cannot open video")
        previous = -1
        last_sample = -1
        while True:
            ok, frame = capture.read()
            if not ok:
                break
            time_ms = round(capture.get(cv2.CAP_PROP_POS_MSEC))
            if time_ms <= previous:
                raise ValueError("video must provide increasing timestamps")
            previous = time_ms
            if last_sample >= 0 and time_ms - last_sample < sample_ms:
                continue
            last_sample = time_ms
            ratio, _ = estimate_chakra_ratio(frame)
            yield time_ms, ratio, cv2.resize(frame, (320, 180), interpolation=cv2.INTER_LINEAR)
        if previous < 0:
            raise ValueError("no decodable video frames")
    finally:
        capture.release()


def compare(samples):
    classes = [ROOT / module / "build/classes/java/main"
               for module in ("recognition-core", "timer-core", "game-huoying")]
    if not all(folder.is_dir() for folder in classes):
        raise ValueError("build :recognition-core:classes and :game-huoying:classes first")
    command = ["java", "-cp", os.pathsep.join(map(str, classes)), str(ROOT / "tools/FusionReplay.java")]
    result = subprocess.run(command, input="".join(signals(samples)), text=True,
                            stdout=subprocess.PIPE, check=True)
    events = {"visual": [], "fused": []}
    suppressed = dict.fromkeys(events, 0)
    for line in result.stdout.splitlines():
        mode, time, decision = line.split(",")
        if decision == "ALREADY_ACTIVE":
            suppressed[mode] += 1
        else:
            events[mode].append(CandidateRow(int(time), "substitution", "", None, 0.4,
                                              f"candidate_only, {mode} replay"))
    return events, suppressed


def self_test():
    blank = np.zeros((180, 320, 3), np.uint8)
    flash = np.full_like(blank, 237)
    puff = blank.copy()
    cv2.circle(puff, (120, 100), 27, (235, 235, 235), -1)
    assert smoke_evidence(blank) == (None, False) and smoke_evidence(flash) == (None, True)
    assert smoke_evidence(puff)[0] is not None
    assert list(signals([(0, 1, flash), (250, 0.75, puff), (251, 0.75, puff)])) == [
        "0,0,\n", "250,0,\n", "251,1,\n"]
    assert list(signals([(0, 1, blank), (33, 1, blank), (66, 0.75, puff),
                         (99, 1, puff), (132, None, blank)])) == [
        "0,0,\n", "33,0,1\n", "66,1,1\n", "99,1,1\n", "132,0,\n"]
    events, _ = compare([(0, 1, blank), (33, 1, blank), (66, 1, puff), (99, 1, puff),
                         (467, 1, blank), (500, 1, blank), (533, 0.75, puff), (566, 0.75, puff)])
    assert [e.time_ms for e in events["visual"]] == [99]
    assert [e.time_ms for e in events["fused"]] == [566]
    print("self-test: ok")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("video", nargs="?", type=Path)
    parser.add_argument("--output-dir", type=Path, default=ROOT / "samples/private/review/fusion")
    parser.add_argument("--sample-ms", type=int, default=33,
                        help="minimum time between analyzed frames, default 33 ms")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()
    if cv2 is None:
        parser.error("OpenCV is required")
    if args.self_test:
        self_test()
        return
    if not args.video or not args.video.is_file():
        parser.error("provide a local video file")
    paths = {name: args.output_dir / name / args.video.with_suffix(".csv").name for name in ("visual", "fused")}
    if any(path.exists() for path in paths.values()):
        parser.error("output already exists, choose a fresh --output-dir")
    try:
        events, suppressed = compare(read_video(args.video, args.sample_ms))
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        parser.error(str(error))
    for name, path in paths.items():
        write_csv(path, events[name])
        print(f"{name}: {len(events[name])} starts, {suppressed[name]} during cooldown, {path}")


if __name__ == "__main__":
    main()
