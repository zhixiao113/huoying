#!/usr/bin/env python3
"""Interactively create local labels for a Huoying gameplay recording.

The labeler is deliberately offline and conservative. It moves a cursor through
the video, records events at the current timestamp, and writes the same CSV
shape used by the recognition evaluation tools. Existing files are never
replaced unless ``--force`` is supplied when saving.

OpenCV is optional at import time. ``--self-test`` and CSV editing logic work
without it. Video navigation and preview export require ``opencv-python`` in
the local environment.
"""

from __future__ import annotations

import argparse
import csv
import math
import shlex
import sys
import tempfile
from dataclasses import dataclass
from pathlib import Path
from typing import Iterable, Sequence


try:
    import cv2
except ImportError as error:  # pragma: no cover - depends on local tooling
    cv2 = None
    _OPENCV_ERROR = error
else:
    _OPENCV_ERROR = None


CSV_FIELDS = ("time_ms", "event", "opponent", "chakra_ratio", "confidence", "notes")
CORE_EVENT_TYPES = ("substitution", "chakra_drop", "opponent_seen", "chakra_sample")
AUXILIARY_EVENT_TYPES = ("hit", "effect_occlusion")
EVENT_TYPES = CORE_EVENT_TYPES + AUXILIARY_EVENT_TYPES


class LabelerError(RuntimeError):
    """Raised when a video, command, or label row is invalid."""


@dataclass(frozen=True)
class LabelRow:
    time_ms: int
    event: str
    opponent: str = ""
    chakra_ratio: float | None = None
    confidence: float | None = None
    notes: str = ""

    def __post_init__(self) -> None:
        if self.time_ms < 0:
            raise LabelerError("time_ms must be non-negative")
        if self.event not in EVENT_TYPES:
            raise LabelerError(f"event must be one of {', '.join(EVENT_TYPES)}")
        for value, name in ((self.chakra_ratio, "chakra_ratio"), (self.confidence, "confidence")):
            if value is not None and (not math.isfinite(value) or value < 0 or value > 1):
                raise LabelerError(f"{name} must be between 0 and 1")
        if self.event == "opponent_seen" and not self.opponent.strip():
            raise LabelerError("opponent_seen requires opponent=...")
        if self.event == "chakra_sample" and self.chakra_ratio is None:
            raise LabelerError("chakra_sample requires chakra_ratio=...")


def _optional_float(raw: str, field: str) -> float | None:
    value = raw.strip()
    if not value:
        return None
    try:
        number = float(value)
    except ValueError as error:
        raise LabelerError(f"{field} must be between 0 and 1") from error
    if not math.isfinite(number) or number < 0 or number > 1:
        raise LabelerError(f"{field} must be between 0 and 1")
    return number


def load_labels(path: Path) -> list[LabelRow]:
    """Read and validate a label CSV, accepting an empty template."""

    if not path.is_file():
        raise LabelerError(f"label CSV does not exist: {path}")
    with path.open("r", encoding="utf-8-sig", newline="") as stream:
        reader = csv.DictReader(stream)
        if reader.fieldnames is None:
            raise LabelerError(f"{path}: missing CSV header")
        missing = [field for field in CSV_FIELDS if field not in reader.fieldnames]
        if missing:
            raise LabelerError(f"{path}: missing columns {', '.join(missing)}")
        rows: list[LabelRow] = []
        for row_number, row in enumerate(reader, start=2):
            if not any((value or "").strip() for value in row.values()):
                continue
            raw_time = (row.get("time_ms") or "").strip()
            if not raw_time.isdigit():
                raise LabelerError(f"{path}:{row_number}: time_ms must be a non-negative integer")
            rows.append(
                LabelRow(
                    time_ms=int(raw_time),
                    event=(row.get("event") or "").strip(),
                    opponent=(row.get("opponent") or "").strip(),
                    chakra_ratio=_optional_float(row.get("chakra_ratio") or "", "chakra_ratio"),
                    confidence=_optional_float(row.get("confidence") or "", "confidence"),
                    notes=(row.get("notes") or "").strip(),
                )
            )
    return sorted(rows, key=lambda row: (row.time_ms, row.event))


def write_labels(path: Path, rows: Iterable[LabelRow], *, force: bool = False) -> None:
    """Write rows atomically, protecting an existing label file by default."""

    if path.exists() and not force:
        raise LabelerError(f"output already exists: {path}. Use --force to replace it")
    path.parent.mkdir(parents=True, exist_ok=True)
    ordered = sorted(rows, key=lambda row: (row.time_ms, row.event))
    with tempfile.NamedTemporaryFile(
        mode="w", encoding="utf-8", newline="", dir=path.parent, prefix=f".{path.name}.", suffix=".tmp", delete=False
    ) as stream:
        temporary = Path(stream.name)
        writer = csv.DictWriter(stream, fieldnames=CSV_FIELDS)
        writer.writeheader()
        for row in ordered:
            writer.writerow(
                {
                    "time_ms": row.time_ms,
                    "event": row.event,
                    "opponent": row.opponent,
                    "chakra_ratio": "" if row.chakra_ratio is None else f"{row.chakra_ratio:.6f}",
                    "confidence": "" if row.confidence is None else f"{row.confidence:.6f}",
                    "notes": row.notes,
                }
            )
    try:
        temporary.replace(path)
    except OSError:
        temporary.unlink(missing_ok=True)
        raise


class VideoCursor:
    """Small OpenCV-backed cursor with millisecond seeking and frame preview."""

    def __init__(self, video: Path) -> None:
        if cv2 is None:
            raise LabelerError(
                "OpenCV is required for video navigation. Install it locally with python -m pip install opencv-python"
            ) from _OPENCV_ERROR
        if not video.is_file():
            raise LabelerError(f"video does not exist: {video}")
        self.video = video
        self.capture = cv2.VideoCapture(str(video))
        if not self.capture.isOpened():
            self.capture.release()
            raise LabelerError(f"OpenCV could not open video: {video}")
        self.fps = float(self.capture.get(cv2.CAP_PROP_FPS) or 0)
        if not math.isfinite(self.fps) or self.fps <= 0:
            self.fps = 30.0
        self.frame_count = int(self.capture.get(cv2.CAP_PROP_FRAME_COUNT) or 0)
        self.duration_ms = int(round(self.frame_count * 1000 / self.fps)) if self.frame_count else 0
        self.position_ms = 0

    def close(self) -> None:
        self.capture.release()

    def seek(self, time_ms: int) -> None:
        self.position_ms = max(0, min(self.duration_ms, int(time_ms))) if self.duration_ms else max(0, int(time_ms))
        self.capture.set(cv2.CAP_PROP_POS_MSEC, self.position_ms)

    def step(self, frame_delta: int) -> None:
        self.seek(self.position_ms + round(frame_delta * 1000 / self.fps))

    def read(self):
        self.capture.set(cv2.CAP_PROP_POS_MSEC, self.position_ms)
        ok, frame = self.capture.read()
        if not ok:
            return None
        actual = self.capture.get(cv2.CAP_PROP_POS_MSEC)
        if math.isfinite(actual) and actual >= 0:
            self.position_ms = int(round(actual))
        return frame

    def save_preview(self, output: Path) -> None:
        frame = self.read()
        if frame is None:
            raise LabelerError(f"could not read frame at {self.position_ms} ms")
        output.parent.mkdir(parents=True, exist_ok=True)
        if not cv2.imwrite(str(output), frame):
            raise LabelerError(f"could not write preview: {output}")


def _default_output(video: Path) -> Path:
    labels_dir = video.parent.parent / "labels" if video.parent.name == "raw" else video.parent / "labels"
    return labels_dir / f"{video.stem}.csv"


def _parse_label_command(tokens: list[str], current_ms: int) -> LabelRow:
    if not tokens:
        raise LabelerError("usage: label EVENT [opponent=NAME] [chakra_ratio=0.72] [confidence=0.9] [notes=TEXT]")
    event = tokens[0]
    values: dict[str, str] = {}
    for token in tokens[1:]:
        if "=" not in token:
            raise LabelerError(f"label option must use key=value: {token}")
        key, value = token.split("=", 1)
        if key not in ("time_ms", "opponent", "chakra_ratio", "confidence", "notes"):
            raise LabelerError(f"unknown label option: {key}")
        values[key] = value
    raw_time = values.get("time_ms", str(current_ms))
    if not raw_time.isdigit():
        raise LabelerError("time_ms must be a non-negative integer")
    return LabelRow(
        time_ms=int(raw_time),
        event=event,
        opponent=values.get("opponent", ""),
        chakra_ratio=_optional_float(values.get("chakra_ratio", ""), "chakra_ratio"),
        confidence=_optional_float(values.get("confidence", ""), "confidence"),
        notes=values.get("notes", ""),
    )


def _command_tokens(line: str) -> list[str]:
    """Split a command while preserving Windows path backslashes."""

    # ``shlex``'s POSIX mode treats a Windows path's backslash as an escape
    # character.  Non-POSIX mode preserves it, and the small quote cleanup
    # keeps quoted paths convenient at the prompt.
    return [token.strip('"') for token in shlex.split(line, posix=False)]


def run_repl(cursor: VideoCursor, rows: list[LabelRow], output: Path, *, force: bool) -> list[LabelRow]:
    print("输入 help 查看命令。当前时间会作为新标签的默认 time_ms。")
    while True:
        try:
            line = input(f"[{cursor.position_ms} ms] label> ").strip()
        except EOFError:
            print()
            break
        if not line:
            continue
        try:
            tokens = _command_tokens(line)
            command, args = tokens[0].lower(), tokens[1:]
            if command in ("quit", "exit", "q"):
                break
            if command == "help":
                print(
                    "命令: next [帧数], prev [帧数], goto 毫秒, show [预览.jpg], "
                    "label 事件 [key=value...], list, delete 序号, save, quit"
                )
            elif command == "next":
                cursor.step(int(args[0]) if args else 1)
            elif command == "prev":
                cursor.step(-(int(args[0]) if args else 1))
            elif command == "goto":
                if len(args) != 1:
                    raise LabelerError("usage: goto MILLISECONDS")
                cursor.seek(int(args[0]))
            elif command == "show":
                preview = Path(args[0]) if args else output.with_suffix(f".{cursor.position_ms}ms.jpg")
                cursor.save_preview(preview)
                print(f"preview: {preview}")
            elif command == "label":
                row = _parse_label_command(args, cursor.position_ms)
                rows.append(row)
                rows.sort(key=lambda item: (item.time_ms, item.event))
                print(f"added #{rows.index(row)} {row.event} at {row.time_ms} ms")
            elif command == "list":
                for index, row in enumerate(rows):
                    print(f"{index}: {row.time_ms} ms {row.event} {row.opponent} {row.chakra_ratio or ''} {row.notes}")
            elif command == "delete":
                if len(args) != 1:
                    raise LabelerError("usage: delete INDEX")
                del rows[int(args[0])]
            elif command == "save":
                write_labels(output, rows, force=force)
                print(f"saved {len(rows)} rows to {output}")
            else:
                raise LabelerError(f"unknown command: {command}. Type help")
        except (OSError, ValueError, LabelerError) as error:
            print(f"error: {error}")
    return rows


def _self_test() -> None:
    with tempfile.TemporaryDirectory() as directory:
        root = Path(directory)
        path = root / "labels.csv"
        rows = [
            LabelRow(100, "opponent_seen", opponent="宇智波鼬", confidence=0.9),
            LabelRow(1200, "substitution", notes="manual"),
            LabelRow(1400, "chakra_sample", chakra_ratio=0.72),
            LabelRow(1500, "effect_occlusion", notes="高特效"),
        ]
        write_labels(path, rows)
        loaded = load_labels(path)
        assert loaded == rows
        try:
            write_labels(path, rows)
        except LabelerError:
            pass
        else:
            raise AssertionError("existing output must be protected")
        write_labels(path, rows, force=True)
    assert _parse_label_command(["hit", "notes=受击"], 99).time_ms == 99
    print("self-test: ok")


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("video", type=Path, nargs="?", help="local MP4/WebM path")
    parser.add_argument("--output", type=Path, help="label CSV, defaulting to samples/private/labels/<video>.csv")
    parser.add_argument("--existing", type=Path, help="load an existing CSV before interactive editing")
    parser.add_argument("--force", action="store_true", help="allow replacing an existing CSV on save")
    parser.add_argument("--self-test", action="store_true", help="run CSV and command self-tests")
    args = parser.parse_args(argv)
    if args.self_test:
        _self_test()
        return 0
    if args.video is None:
        parser.error("video is required unless --self-test is used")
    output = args.output or _default_output(args.video)
    existing = args.existing or (output if output.is_file() else None)
    try:
        rows = load_labels(existing) if existing else []
        cursor = VideoCursor(args.video)
        try:
            print(f"video={args.video} fps={cursor.fps:.3f} frames={cursor.frame_count} durationMs={cursor.duration_ms}")
            run_repl(cursor, rows, output, force=args.force)
        finally:
            cursor.close()
    except LabelerError as error:
        print(f"error: {error}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
