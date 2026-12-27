#!/usr/bin/env python3
"""Evaluate offline recognition events against manually reviewed CSV labels.

The script uses only the Python standard library.  It deliberately evaluates
event timestamps instead of video pixels, so model and screen-capture code can
be changed without changing the evaluation format.
"""

from __future__ import annotations

import argparse
import csv
import json
import math
import statistics
import sys
import tempfile
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Iterable, Sequence


CONTEXT_TYPES = ("hit", "effect_occlusion")
EVENT_TYPES = (
    "substitution",
    "chakra_drop",
    "opponent_seen",
    "chakra_sample",
) + CONTEXT_TYPES
REQUIRED_COLUMNS = ("time_ms", "event")
OPTIONAL_COLUMNS = ("opponent", "chakra_ratio", "confidence", "notes")


@dataclass(frozen=True)
class Event:
    time_ms: int
    event: str
    opponent: str = ""
    chakra_ratio: float | None = None
    confidence: float | None = None
    notes: str = ""


class CsvFormatError(ValueError):
    """Raised when a label or prediction CSV violates the local format."""


def _parse_int(raw: str, path: Path, row_number: int, column: str) -> int:
    value = raw.strip()
    if (not value or (value.startswith(("+", "-")) and not value[1:].isdigit())
            or not value.isdigit()):
        raise CsvFormatError(f"{path}:{row_number}: {column} must be a non-negative integer")
    return int(value)


def _parse_ratio(raw: str, path: Path, row_number: int, column: str) -> float | None:
    value = raw.strip()
    if not value:
        return None
    try:
        number = float(value)
    except ValueError as exc:
        raise CsvFormatError(f"{path}:{row_number}: {column} must be between 0 and 1") from exc
    if not math.isfinite(number) or number < 0 or number > 1:
        raise CsvFormatError(f"{path}:{row_number}: {column} must be between 0 and 1")
    return number


def load_events(path: Path) -> list[Event]:
    """Load one CSV file and validate every row before evaluation."""

    if not path.is_file():
        raise CsvFormatError(f"CSV file does not exist: {path}")
    with path.open("r", encoding="utf-8-sig", newline="") as stream:
        reader = csv.DictReader(stream)
        if reader.fieldnames is None:
            raise CsvFormatError(f"{path}: missing CSV header")
        missing = [column for column in REQUIRED_COLUMNS if column not in reader.fieldnames]
        if missing:
            raise CsvFormatError(f"{path}: missing columns {', '.join(missing)}")
        unknown = [column for column in reader.fieldnames if column not in REQUIRED_COLUMNS + OPTIONAL_COLUMNS]
        if unknown:
            raise CsvFormatError(f"{path}: unknown columns {', '.join(unknown)}")

        events: list[Event] = []
        for row_number, row in enumerate(reader, start=2):
            if None in row:
                raise CsvFormatError(f"{path}:{row_number}: too many columns")
            if not any((value or "").strip() for value in row.values()):
                continue
            event = (row.get("event") or "").strip()
            if event not in EVENT_TYPES:
                allowed = ", ".join(EVENT_TYPES)
                raise CsvFormatError(f"{path}:{row_number}: event must be one of {allowed}")
            time_ms = _parse_int(row.get("time_ms") or "", path, row_number, "time_ms")
            opponent = (row.get("opponent") or "").strip()
            ratio = _parse_ratio(row.get("chakra_ratio") or "", path, row_number, "chakra_ratio")
            confidence = _parse_ratio(row.get("confidence") or "", path, row_number, "confidence")
            if event == "chakra_sample" and ratio is None:
                raise CsvFormatError(f"{path}:{row_number}: chakra_sample requires chakra_ratio")
            if event == "opponent_seen" and not opponent:
                raise CsvFormatError(f"{path}:{row_number}: opponent_seen requires opponent")
            events.append(
                Event(
                    time_ms=time_ms,
                    event=event,
                    opponent=opponent,
                    chakra_ratio=ratio,
                    confidence=confidence,
                    notes=(row.get("notes") or "").strip(),
                )
            )
    return sorted(events, key=lambda item: (item.time_ms, item.event))


def _match_by_time(
    truth: Sequence[Event], predictions: Sequence[Event], tolerance_ms: int
) -> tuple[list[tuple[Event, Event]], list[Event], list[Event]]:
    """Greedily match each truth event with the closest unused prediction."""

    used: set[int] = set()
    matches: list[tuple[Event, Event]] = []
    false_negatives: list[Event] = []
    for expected in truth:
        candidates = [
            (abs(candidate.time_ms - expected.time_ms), index, candidate)
            for index, candidate in enumerate(predictions)
            if index not in used and abs(candidate.time_ms - expected.time_ms) <= tolerance_ms
        ]
        if not candidates:
            false_negatives.append(expected)
            continue
        _, index, actual = min(candidates, key=lambda item: (item[0], item[1]))
        used.add(index)
        matches.append((expected, actual))
    false_positives = [candidate for index, candidate in enumerate(predictions) if index not in used]
    return matches, false_negatives, false_positives


def _percentile(values: Sequence[int], percentile: float) -> float | None:
    if not values:
        return None
    ordered = sorted(values)
    if len(ordered) == 1:
        return float(ordered[0])
    position = (len(ordered) - 1) * percentile
    lower = math.floor(position)
    upper = math.ceil(position)
    if lower == upper:
        return float(ordered[lower])
    weight = position - lower
    return ordered[lower] + (ordered[upper] - ordered[lower]) * weight


def _event_metrics(
    truth: Sequence[Event], predictions: Sequence[Event], tolerance_ms: int, duplicate_window_ms: int
) -> dict[str, object]:
    matches, false_negatives, false_positives = _match_by_time(truth, predictions, tolerance_ms)
    matched_prediction_times = [actual.time_ms for _, actual in matches]
    duplicates = [
        event
        for event in false_positives
        if any(abs(event.time_ms - matched_time) <= duplicate_window_ms for matched_time in matched_prediction_times)
    ]
    duplicate_ids = {id(event) for event in duplicates}
    delays = [actual.time_ms - expected.time_ms for expected, actual in matches]
    true_positive = len(matches)
    false_positive = len(false_positives)
    false_negative = len(false_negatives)
    precision = true_positive / (true_positive + false_positive) if true_positive + false_positive else None
    recall = true_positive / (true_positive + false_negative) if true_positive + false_negative else None
    total = 2 * true_positive + false_positive + false_negative
    f1 = 2 * true_positive / total if total else None
    return {
        "truth": len(truth),
        "predictions": len(predictions),
        "truePositive": true_positive,
        "falsePositive": false_positive,
        "falseNegative": false_negative,
        "duplicateTrigger": len(duplicate_ids),
        "precision": precision,
        "recall": recall,
        "f1": f1,
        "delayMs": {
            "mean": statistics.fmean(delays) if delays else None,
            "median": statistics.median(delays) if delays else None,
            "p95": _percentile(delays, 0.95),
            "values": delays,
        },
        "unmatchedTruth": [asdict(item) for item in false_negatives],
        "unmatchedPredictions": [asdict(item) for item in false_positives],
    }


def _chakra_metrics(truth: Sequence[Event], predictions: Sequence[Event], tolerance_ms: int) -> dict[str, object]:
    matches, false_negatives, false_positives = _match_by_time(truth, predictions, tolerance_ms)
    errors = [
        abs(actual.chakra_ratio - expected.chakra_ratio)
        for expected, actual in matches
        if expected.chakra_ratio is not None and actual.chakra_ratio is not None
    ]
    return {
        "truth": len(truth),
        "predictions": len(predictions),
        "matched": len(matches),
        "missing": len(false_negatives),
        "extra": len(false_positives),
        "ratioMae": statistics.fmean(errors) if errors else None,
        "ratioMaxAbsoluteError": max(errors) if errors else None,
        "ratioSamples": len(errors),
    }


def reviewed_windows(label_path: Path, margin_ms: int) -> list[list[int]] | None:
    """Optional, inclusive intervals for partially reviewed footage."""
    path = label_path.with_suffix(".windows.json")
    if not path.exists():
        return None
    try:
        windows = json.loads(path.read_text(encoding="utf-8-sig"))
    except (OSError, ValueError) as exc:
        raise CsvFormatError(f"{path}: cannot read review windows: {exc}") from exc
    if not isinstance(windows, list) or not windows:
        raise CsvFormatError(f"{path}: expected a non-empty list of [start_ms, end_ms]")
    previous_end = None
    for pair in windows:
        if (not isinstance(pair, list) or len(pair) != 2
                or any(type(t) is not int for t in pair) or not 0 <= pair[0] <= pair[1]):
            raise CsvFormatError(f"{path}: invalid review window {pair!r}")
        # Matching and duplicate checks must never cross an unreviewed gap.
        if previous_end is not None and pair[0] - previous_end <= margin_ms:
            raise CsvFormatError(f"{path}: windows must be ordered and separated by more than {margin_ms} ms")
        previous_end = pair[1]
    return windows


def evaluate_pair(label_path: Path, prediction_path: Path, tolerance_ms: int, duplicate_window_ms: int) -> dict[str, object]:
    labels = load_events(label_path)
    predictions = load_events(prediction_path)
    if any("candidate_only" in item.notes for item in labels):
        raise CsvFormatError(f"{label_path}: unreviewed candidates cannot be used as labels")
    window_margin = max(tolerance_ms, duplicate_window_ms)
    windows = reviewed_windows(label_path, 2 * window_margin)
    if windows:
        def reviewed(item: Event) -> bool:
            return any(start <= item.time_ms <= end for start, end in windows)

        if not all(map(reviewed, labels)):
            raise CsvFormatError(f"{label_path}: label outside reviewed windows")
        # Keep edge predictions when they could match a reviewed label within
        # the configured tolerance. Other predictions outside reviewed footage
        # remain out of scope and cannot inflate the false-positive count.
        predictions = [
            item for item in predictions
            if reviewed(item) or any(
                expected.event == item.event
                and abs(expected.time_ms - item.time_ms) <= tolerance_ms
                for expected in labels
            )
        ]
    result: dict[str, object] = {
        "reviewedWindowsMs": windows,
        "context": {kind: sum(item.event == kind for item in labels) for kind in CONTEXT_TYPES},
        "labelFile": str(label_path),
        "predictionFile": str(prediction_path),
        "toleranceMs": tolerance_ms,
        "duplicateWindowMs": duplicate_window_ms,
        "events": {},
    }
    event_results = result["events"]
    assert isinstance(event_results, dict)
    for event_type in ("substitution", "chakra_drop", "opponent_seen"):
        event_results[event_type] = _event_metrics(
            [item for item in labels if item.event == event_type],
            [item for item in predictions if item.event == event_type],
            tolerance_ms,
            duplicate_window_ms,
        )
    event_results["chakra_sample"] = _chakra_metrics(
        [item for item in labels if item.event == "chakra_sample"],
        [item for item in predictions if item.event == "chakra_sample"],
        tolerance_ms,
    )
    # Name agreement is tracked separately because a close timestamp with a wrong
    # name should not inflate the event detector's timing score.
    name_pairs, _, _ = _match_by_time(
        [item for item in labels if item.event == "opponent_seen"],
        [item for item in predictions if item.event == "opponent_seen"],
        tolerance_ms,
    )
    name_matches = sum(expected.opponent == actual.opponent for expected, actual in name_pairs)
    event_results["opponent_seen"]["nameMatch"] = name_matches
    event_results["opponent_seen"]["nameMismatch"] = len(name_pairs) - name_matches
    return result


def _resolve_pairs(labels: Path, predictions: Path) -> list[tuple[Path, Path]]:
    if labels.is_file() and predictions.is_file():
        return [(labels, predictions)]
    if not labels.is_dir() or not predictions.is_dir():
        raise CsvFormatError("labels and predictions must both be files or both be directories")
    pairs: list[tuple[Path, Path]] = []
    for label_path in sorted(labels.glob("*.csv")):
        prediction_path = predictions / label_path.name
        if not prediction_path.is_file():
            raise CsvFormatError(f"missing prediction CSV for {label_path.name}: {prediction_path}")
        pairs.append((label_path, prediction_path))
    if not pairs:
        raise CsvFormatError(f"no CSV files found in {labels}")
    return pairs


def _aggregate(results: Sequence[dict[str, object]]) -> dict[str, object]:
    aggregate: dict[str, object] = {"files": len(results), "events": {}}
    events = aggregate["events"]
    assert isinstance(events, dict)
    for event_type in ("substitution", "chakra_drop", "opponent_seen"):
        counts = {key: 0 for key in ("truth", "predictions", "truePositive", "falsePositive", "falseNegative", "duplicateTrigger")}
        delays: list[int] = []
        name_match = name_mismatch = 0
        for result in results:
            event_result = result["events"][event_type]
            assert isinstance(event_result, dict)
            for key in counts:
                counts[key] += int(event_result[key])
            delays.extend(event_result["delayMs"]["values"])
            name_match += int(event_result.get("nameMatch", 0))
            name_mismatch += int(event_result.get("nameMismatch", 0))
        tp = counts["truePositive"]
        fp = counts["falsePositive"]
        fn = counts["falseNegative"]
        precision = tp / (tp + fp) if tp + fp else None
        recall = tp / (tp + fn) if tp + fn else None
        events[event_type] = {
            **counts,
            "precision": precision,
            "recall": recall,
            "f1": 2 * tp / (2 * tp + fp + fn) if tp + fp + fn else None,
            "delayMs": {
                "mean": statistics.fmean(delays) if delays else None,
                "median": statistics.median(delays) if delays else None,
                "p95": _percentile(delays, 0.95),
                "values": delays,
            },
        }
        if event_type == "opponent_seen":
            events[event_type]["nameMatch"] = name_match
            events[event_type]["nameMismatch"] = name_mismatch
    chakra_results = [result["events"]["chakra_sample"] for result in results]
    sample_count = sum(item["ratioSamples"] for item in chakra_results)
    total_error = sum(item["ratioMae"] * item["ratioSamples"] for item in chakra_results if item["ratioSamples"])
    max_errors = [result["events"]["chakra_sample"]["ratioMaxAbsoluteError"] for result in results if result["events"]["chakra_sample"]["ratioMaxAbsoluteError"] is not None]
    events["chakra_sample"] = {
        "truth": sum(int(item["truth"]) for item in chakra_results),
        "predictions": sum(int(item["predictions"]) for item in chakra_results),
        "matched": sum(int(item["matched"]) for item in chakra_results),
        "missing": sum(int(item["missing"]) for item in chakra_results),
        "extra": sum(int(item["extra"]) for item in chakra_results),
        "ratioSamples": sample_count,
        "ratioMae": total_error / sample_count if sample_count else None,
        "ratioMaxAbsoluteError": max(max_errors) if max_errors else None,
    }
    return aggregate


def _print_summary(report: dict[str, object]) -> None:
    aggregate = report["aggregate"]
    assert isinstance(aggregate, dict)
    print(f"files: {aggregate['files']}")
    for result in report["files"]:
        if result["reviewedWindowsMs"]:
            print(f"{result['labelFile']}: reviewed windows only (ms) {result['reviewedWindowsMs']}")
    events = aggregate["events"]
    assert isinstance(events, dict)
    for event_type in ("substitution", "chakra_drop", "opponent_seen"):
        metrics = events[event_type]
        print(
            f"{event_type}: TP={metrics['truePositive']} FP={metrics['falsePositive']} "
            f"FN={metrics['falseNegative']} duplicates={metrics['duplicateTrigger']} "
            f"precision={_format_number(metrics['precision'])} recall={_format_number(metrics['recall'])} "
            f"meanDelayMs={_format_number(metrics['delayMs']['mean'])}"
        )
    chakra = events["chakra_sample"]
    print(
        f"chakra_sample: matched={chakra['matched']} missing={chakra['missing']} extra={chakra['extra']} "
        f"MAE={_format_number(chakra['ratioMae'])} maxError={_format_number(chakra['ratioMaxAbsoluteError'])}"
    )


def _format_number(value: object) -> str:
    if value is None:
        return "n/a"
    if isinstance(value, float):
        return f"{value:.4f}"
    return str(value)


def _self_test() -> None:
    with tempfile.TemporaryDirectory() as directory:
        root = Path(directory)
        labels = root / "demo.csv"
        predictions = root / "demo-predictions.csv"
        labels.write_text(
            "time_ms,event,opponent,chakra_ratio,confidence,notes\n"
            "1000,substitution,Ninja A,,,start\n"
            "1002,hit,,,,impact\n"
            "1003,effect_occlusion,,,,flash\n"
            "2000,chakra_drop,Ninja A,0.50,,drop\n"
            "2500,chakra_sample,Ninja A,0.50,,sample\n",
            encoding="utf-8",
        )
        predictions.write_text(
            "time_ms,event,opponent,chakra_ratio,confidence,notes\n"
            "1100,substitution,Ninja A,,,hit\n"
            "2050,chakra_drop,Ninja A,0.48,,hit\n"
            "2600,chakra_sample,Ninja A,0.53,,sample\n"
            "2800,chakra_drop,Ninja A,0.47,,duplicate\n",
            encoding="utf-8",
        )
        report = evaluate_pair(labels, predictions, 200, 1000)
        substitution = report["events"]["substitution"]
        chakra_drop = report["events"]["chakra_drop"]
        assert substitution["truePositive"] == 1 and substitution["falseNegative"] == 0
        assert chakra_drop["truePositive"] == 1 and chakra_drop["falsePositive"] == 1
        assert chakra_drop["duplicateTrigger"] == 1
        assert report["events"]["chakra_sample"]["ratioSamples"] == 1
        assert report["context"] == {"hit": 1, "effect_occlusion": 1}
        window_file = labels.with_suffix(".windows.json")
        window_file.write_text("[[1000,2600]]", encoding="utf-8")
        partial = evaluate_pair(labels, predictions, 200, 1000)
        assert partial["events"]["chakra_drop"]["falsePositive"] == 0
        assert partial["events"]["chakra_sample"]["matched"] == 1
        edge_labels = root / "edge.csv"
        edge_predictions = root / "edge-predictions.csv"
        edge_labels.write_text(
            "time_ms,event,opponent,chakra_ratio,confidence,notes\n"
            "1000,substitution,,,,right boundary\n"
            "5000,substitution,,,,left boundary\n",
            encoding="utf-8",
        )
        edge_predictions.write_text(
            "time_ms,event,opponent,chakra_ratio,confidence,notes\n"
            "800,substitution,,,,left of first window\n"
            "1200,substitution,,,,right of first window\n"
            "1801,substitution,,,,outside tolerance\n"
            "4800,substitution,,,,left of second window\n"
            "5200,substitution,,,,right of second window\n"
            "7000,substitution,,,,unreviewed gap\n",
            encoding="utf-8",
        )
        edge_labels.with_suffix(".windows.json").write_text("[[1000,1000],[5000,5000]]", encoding="utf-8")
        edge = evaluate_pair(edge_labels, edge_predictions, 200, 1000)["events"]["substitution"]
        assert edge["truePositive"] == 2 and edge["falseNegative"] == 0
        assert edge["falsePositive"] == 2 and edge["duplicateTrigger"] == 2
        for invalid in ("[]", "[[0,999]]", "[[0,2000],[2200,3000]]", "[[0,true]]"):
            window_file.write_text(invalid, encoding="utf-8")
            try:
                evaluate_pair(labels, predictions, 200, 1000)
            except CsvFormatError:
                continue
            raise AssertionError(f"invalid review windows accepted: {invalid}")
        edge_labels.with_suffix(".windows.json").write_text("[[1000,1000],[2500,2500]]", encoding="utf-8")
        try:
            evaluate_pair(edge_labels, edge_predictions, 200, 1000)
        except CsvFormatError:
            pass
        else:
            raise AssertionError("overlapping tolerance regions across review windows were accepted")
    print("self-test: ok")


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--labels", type=Path, help="one label CSV or a directory of label CSV files")
    parser.add_argument("--predictions", type=Path, help="one prediction CSV or a directory of prediction CSV files")
    parser.add_argument("--tolerance-ms", type=int, default=1000, help="maximum timestamp distance for a match")
    parser.add_argument("--duplicate-window-ms", type=int, default=1000, help="window for counting extra triggers as duplicates")
    parser.add_argument("--json-out", type=Path, help="write the complete report as JSON")
    parser.add_argument("--self-test", action="store_true", help="run the built-in parser and metric test")
    args = parser.parse_args(argv)
    if args.self_test:
        _self_test()
        return 0
    if args.labels is None or args.predictions is None:
        parser.error("--labels and --predictions are required unless --self-test is used")
    if args.tolerance_ms < 0 or args.duplicate_window_ms < 0:
        parser.error("timestamp windows must be non-negative")
    try:
        pairs = _resolve_pairs(args.labels, args.predictions)
        results = [evaluate_pair(label, prediction, args.tolerance_ms, args.duplicate_window_ms) for label, prediction in pairs]
    except CsvFormatError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2
    report = {
        "formatVersion": 1,
        "aggregate": _aggregate(results),
        "files": results,
    }
    _print_summary(report)
    if args.json_out:
        args.json_out.parent.mkdir(parents=True, exist_ok=True)
        args.json_out.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
