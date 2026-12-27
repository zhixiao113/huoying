#!/usr/bin/env python3
"""Extract conservative, uncalibrated candidates from a local Huoying video.

This tool is a data-preparation helper. It reads the candidate ROI documented
in docs/huoying-screen-layout.md and writes the B-04 CSV format. It never calls
the backend, sends a network request, or treats a visual candidate as a proven
substitution event.

OpenCV is intentionally kept as an optional tool dependency. The production
recognizer still needs labeled footage and a calibrated model or rule set.
"""

from __future__ import annotations

import argparse
import csv
import math
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Iterable, Sequence


try:
    import cv2
    import numpy as np
except ImportError as error:  # pragma: no cover - exercised on machines without OpenCV
    cv2 = None
    np = None
    _OPENCV_ERROR = error
else:
    _OPENCV_ERROR = None


CSV_FIELDS = ("time_ms", "event", "opponent", "chakra_ratio", "confidence", "notes")
ROI_LAYOUT = {
    "opponent_chakra": (0.8275, 0.0925, 0.8325, 0.1045),  # first diamond center patch
    "center_change": (0.15, 0.18, 0.85, 0.90),
}


class CandidateExtractionError(RuntimeError):
    """Raised when a video cannot be read or a parameter is invalid."""


@dataclass(frozen=True)
class CandidateRow:
    time_ms: int
    event: str
    opponent: str
    chakra_ratio: float | None
    confidence: float
    notes: str


def _require_opencv() -> None:
    if cv2 is None or np is None:
        raise CandidateExtractionError(
            "OpenCV is required. Install it in the local environment with "
            "python -m pip install opencv-python"
        ) from _OPENCV_ERROR


def _validate_roi_layout() -> None:
    for name, (x0, y0, x1, y1) in ROI_LAYOUT.items():
        if not (0 <= x0 < x1 <= 1 and 0 <= y0 < y1 <= 1):
            raise CandidateExtractionError(f"invalid ROI layout: {name}")


def _relative_roi(frame: "np.ndarray", roi: tuple[float, float, float, float]) -> "np.ndarray":
    height, width = frame.shape[:2]
    x0, y0, x1, y1 = roi
    left = max(0, min(width - 1, int(round(x0 * width))))
    top = max(0, min(height - 1, int(round(y0 * height))))
    right = max(left + 1, min(width, int(round(x1 * width))))
    bottom = max(top + 1, min(height, int(round(y1 * height))))
    return frame[top:bottom, left:right]


def estimate_chakra_ratio(frame: "np.ndarray") -> tuple[float | None, float]:
    """Read four right-aligned replay diamonds. Abstain on uncertain colors or layout."""
    _require_opencv()
    x0, y0, x1, y1 = ROI_LAYOUT["opponent_chakra"]
    # Alternate between the centers and the gaps. The gaps reject uniform
    # gold/blue effects, especially when all four slots look identical.
    colors = []
    for i in range(7):
        dx = i * 0.0078
        patch = _relative_roi(frame, (x0 + dx, y0, x1 + dx, y1))
        colors.append(np.median(patch, axis=(0, 1)))

    slots = []
    for b, g, r in colors[::2]:
        if b > 190 and g > 155 and b - r > 35:
            slots.append("blue")
        elif 55 < b < 150 and g < 100 and b - r > 30:
            slots.append("empty")
        elif r > 205 and g > 120 and r - b > 100:
            slots.append("gold")
        else:
            return None, 0.0

    count = slots.count("blue")
    if slots == ["gold"] * 4:
        count = 4
    elif slots != ["empty"] * (4 - count) + ["blue"] * count:
        return None, 0.0
    slot_green = np.median([g for _, g, _ in colors[::2]])
    gap_green = np.median([g for _, g, _ in colors[1::2]])
    if count in (0, 4) and abs(slot_green - gap_green) < 30:
        return None, 0.0
    return count / 4, 0.45


@dataclass
class DropTracker:
    """Confirm both baseline and change twice. Never bridge a hidden HUD."""
    baseline: float | None = None
    previous: float | None = None

    def observe(self, ratio: float | None) -> bool:
        if ratio is None:
            self.baseline = self.previous = None
            return False
        if ratio != self.previous:
            self.previous = ratio
            return False
        dropped = self.baseline is not None and ratio < self.baseline
        self.baseline = ratio
        return dropped


def center_change_score(previous: "np.ndarray | None", current: "np.ndarray") -> float:
    """Return normalized mean frame difference for the central gameplay ROI."""

    _require_opencv()
    if previous is None:
        return 0.0
    previous_roi = _relative_roi(previous, ROI_LAYOUT["center_change"])
    current_roi = _relative_roi(current, ROI_LAYOUT["center_change"])
    if previous_roi.shape != current_roi.shape or previous_roi.size == 0:
        return 0.0
    previous_gray = cv2.cvtColor(previous_roi, cv2.COLOR_BGR2GRAY)
    current_gray = cv2.cvtColor(current_roi, cv2.COLOR_BGR2GRAY)
    return float(cv2.absdiff(previous_gray, current_gray).mean() / 255.0)


def extract_candidates(
    video_path: Path,
    *,
    sample_ms: int = 500,
    change_threshold: float = 0.12,
    min_event_gap_ms: int = 1_000,
    max_frames: int | None = None,
    include_motion: bool = True,
) -> list[CandidateRow]:
    """Read a video and return uncalibrated chakra and substitution candidates."""

    _require_opencv()
    if sample_ms < 1:
        raise CandidateExtractionError("sample-ms must be at least 1")
    if not 0 <= change_threshold <= 1:
        raise CandidateExtractionError("change-threshold must be between 0 and 1")
    if min_event_gap_ms < 0:
        raise CandidateExtractionError("min-event-gap-ms must be non-negative")
    if max_frames is not None and max_frames < 1:
        raise CandidateExtractionError("max-frames must be at least 1")
    if not video_path.is_file():
        raise CandidateExtractionError(f"video does not exist: {video_path}")

    capture = cv2.VideoCapture(str(video_path))
    if not capture.isOpened():
        raise CandidateExtractionError(f"OpenCV could not open video: {video_path}")

    rows: list[CandidateRow] = []
    previous_frame: "np.ndarray | None" = None
    previous_time_ms: int | None = None
    was_above_threshold = False
    last_substitution_ms = -10**18
    tracker = DropTracker()
    frame_count = 0
    fps = 0.0
    try:
        fps = float(capture.get(cv2.CAP_PROP_FPS))
        if not math.isfinite(fps) or fps <= 0:
            fps = 0.0
        while (max_frames is None or frame_count < max_frames) and capture.grab():
            frame_count += 1
            position_ms = float(capture.get(cv2.CAP_PROP_POS_MSEC))
            frame_index = frame_count - 1
            time_ms = int(round(position_ms)) if math.isfinite(position_ms) else -1
            if time_ms < 0 or (previous_time_ms is not None and time_ms <= previous_time_ms):
                time_ms = int(round(frame_index * 1000 / fps)) if fps else (previous_time_ms or 0)
            if previous_time_ms is not None and time_ms - previous_time_ms < sample_ms:
                continue

            ok, frame = capture.retrieve()
            if not ok:
                raise CandidateExtractionError(f"cannot decode frame {frame_index}")
            previous_time_ms = time_ms
            ratio, chakra_confidence = estimate_chakra_ratio(frame)
            if ratio is not None:
                rows.append(
                    CandidateRow(
                        time_ms=time_ms,
                        event="chakra_sample",
                        opponent="",
                        chakra_ratio=ratio,
                        confidence=chakra_confidence,
                        notes="candidate_only, four HUD diamonds",
                    )
                )

            if tracker.observe(ratio):
                rows.append(CandidateRow(time_ms, "chakra_drop", "", ratio, chakra_confidence,
                                         "candidate_only, confirmed HUD decrease"))
            if not include_motion:
                continue
            score = center_change_score(previous_frame, frame)
            above_threshold = score >= change_threshold
            if (
                above_threshold
                and not was_above_threshold
                and time_ms - last_substitution_ms >= min_event_gap_ms
            ):
                rows.append(
                    CandidateRow(
                        time_ms=time_ms,
                        event="substitution",
                        opponent="",
                        chakra_ratio=None,
                        confidence=min(0.40, max(0.10, score * 0.5)),
                        notes=(
                            "candidate_only, center ROI frame change, "
                            f"score={score:.4f}, inspect manually"
                        ),
                    )
                )
                last_substitution_ms = time_ms
            was_above_threshold = above_threshold
            previous_frame = frame
    finally:
        capture.release()
    return sorted(rows, key=lambda row: (row.time_ms, row.event))


def write_csv(path: Path, rows: Iterable[CandidateRow]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=CSV_FIELDS)
        writer.writeheader()
        for row in rows:
            writer.writerow(
                {
                    "time_ms": row.time_ms,
                    "event": row.event,
                    "opponent": row.opponent,
                    "chakra_ratio": "" if row.chakra_ratio is None else f"{row.chakra_ratio:.6f}",
                    "confidence": f"{row.confidence:.6f}",
                    "notes": row.notes,
                }
            )


def _self_test() -> None:
    _require_opencv()
    _validate_roi_layout()
    frame = np.zeros((720, 1280, 3), dtype=np.uint8)
    empty, blue, gold = (92, 50, 30), (240, 220, 140), (35, 190, 240)
    for slots, expected in [
        ([empty] * 4, 0), ([empty, empty, blue, blue], 0.5),
        ([empty, blue, blue, blue], 0.75), ([gold] * 4, 1),
        ([empty, blue, empty, blue], None), ([gold, blue, blue, blue], None),
    ]:
        frame[:] = (100, 110, 90)
        for i, color in enumerate(slots):
            x = round((0.83 + i * 0.0156) * 1280)
            frame[64:78, x-5:x+5] = color
        ratio, confidence = estimate_chakra_ratio(frame)
        assert ratio == expected and 0 <= confidence < 0.5
    for color in (gold, blue, empty, (0, 0, 0)):
        frame[:] = color
        assert estimate_chakra_ratio(frame) == (None, 0.0)
    tracker = DropTracker()
    samples = [1, 1, 0.75, 1, 0.75, 0.75, 0.75, None, 0.5, 0.5, 0, 0]
    assert [i for i, value in enumerate(samples) if tracker.observe(value)] == [5, 11]
    changed = frame.copy()
    changed[200:400, 300:600] = (255, 255, 255)
    assert center_change_score(frame, changed) > 0
    assert center_change_score(frame, frame) == 0
    print("self-test: ok")


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("video", type=Path, nargs="?", help="local MP4/WebM path")
    parser.add_argument("--output", type=Path, help="candidate CSV output path")
    parser.add_argument("--sample-ms", type=int, default=500)
    parser.add_argument("--change-threshold", type=float, default=0.12)
    parser.add_argument("--min-event-gap-ms", type=int, default=1_000)
    parser.add_argument("--diamonds-only", action="store_true", help="skip motion-based substitution candidates")
    parser.add_argument("--max-frames", type=int)
    parser.add_argument("--force", action="store_true", help="allow replacing an existing CSV")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args(argv)
    try:
        if args.self_test:
            _self_test()
            return 0
        if args.video is None or args.output is None:
            parser.error("video and --output are required unless --self-test is used")
        if args.output.exists() and not args.force:
            raise CandidateExtractionError(
                f"output already exists: {args.output}. Use --force only for an intentional replacement"
            )
        if args.output.suffix.lower() != ".csv" or args.output.resolve() == args.video.resolve():
            raise CandidateExtractionError("output must be a separate CSV file")
        rows = extract_candidates(
            args.video,
            sample_ms=args.sample_ms,
            change_threshold=args.change_threshold,
            min_event_gap_ms=args.min_event_gap_ms,
            max_frames=args.max_frames,
            include_motion=not args.diamonds_only,
        )
        write_csv(args.output, rows)
        print(f"wrote {len(rows)} candidate rows to {args.output}")
        print("warning: all rows are candidate_only and require manual review")
    except CandidateExtractionError as error:
        print(f"error: {error}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
