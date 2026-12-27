#!/usr/bin/env python3
"""Replay a local recognition CSV into the v1 localhost observations API.

The adapter consumes the CSV format documented by evaluate_recognition.py. It
does not read video pixels or contact remote services. The server timestamps
each observation when it arrives, so --speed 1 is useful for timing checks and
--no-wait is intended for fast smoke tests.
"""

from __future__ import annotations

import argparse
import json
import sys
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Iterable, Sequence
from urllib.error import HTTPError, URLError
from urllib.parse import urlsplit
from urllib.request import Request, urlopen

from evaluate_recognition import CONTEXT_TYPES, CsvFormatError, Event, load_events


DEFAULT_BASE_URL = "http://127.0.0.1:18766/api/v1"
DEFAULT_FRAME_STEP_MS = 33


class ReplayError(RuntimeError):
    """Raised when the local API cannot accept a replay request."""


@dataclass(frozen=True)
class ReplayFrame:
    time_ms: int
    sequence: int
    source_event: str
    payload: dict[str, object]


def validate_local_base_url(value: str) -> str:
    """Require an HTTP URL whose host is localhost or 127.0.0.1."""

    normalized = value.rstrip("/")
    try:
        parsed = urlsplit(normalized)
        hostname = parsed.hostname
        port = parsed.port
    except ValueError as error:
        raise ReplayError("base URL is invalid") from error
    if (parsed.scheme != "http" or hostname not in {"127.0.0.1", "localhost"}
            or parsed.path != "/api/v1" or parsed.username is not None
            or parsed.password is not None or port is None):
        raise ReplayError("base URL must use http://127.0.0.1 or http://localhost")
    if parsed.query or parsed.fragment:
        raise ReplayError("base URL must not contain a query or fragment")
    return normalized


def _confidence(event: Event) -> float:
    return 1.0 if event.confidence is None else event.confidence


def _payload_for_event(event: Event, round_number: int) -> dict[str, object]:
    confidence = _confidence(event)
    name = event.opponent
    chakra = None
    if event.chakra_ratio is not None:
        chakra = {"fillRatio": event.chakra_ratio, "confidence": confidence}
    return {
        "round": round_number,
        "opponent": {
            "name": name,
            "confidence": confidence if name else 0.0,
        },
        "substitutionConfidence": confidence if event.event == "substitution" else 0.0,
        "chakra": chakra,
    }


def build_observations(
    events: Iterable[Event],
    round_number: int = 1,
    substitution_frames: int = 2,
    frame_step_ms: int = DEFAULT_FRAME_STEP_MS,
) -> list[ReplayFrame]:
    """Convert CSV events into ordered v1 observation payloads.

    The Java coordinator requires two consecutive high-confidence frames by
    default. A single substitution event therefore expands to the requested
    number of adjacent frames. The extra frames are replay timing markers, not
    additional labels.
    """

    if round_number < 1:
        raise ReplayError("round must be at least 1")
    if substitution_frames < 1:
        raise ReplayError("substitution-frames must be at least 1")
    if frame_step_ms < 0:
        raise ReplayError("frame-step-ms must be non-negative")

    frames: list[ReplayFrame] = []
    sequence = 0
    for event in events:
        if event.event in CONTEXT_TYPES:
            continue
        repeat = substitution_frames if event.event == "substitution" else 1
        for offset in range(repeat):
            frames.append(
                ReplayFrame(
                    time_ms=event.time_ms + offset * frame_step_ms,
                    sequence=sequence,
                    source_event=event.event,
                    payload=_payload_for_event(event, round_number),
                )
            )
            sequence += 1
    return sorted(frames, key=lambda frame: (frame.time_ms, frame.sequence))


def _request(base_url: str, path: str, method: str, body: dict[str, object] | None = None) -> dict[str, object]:
    payload = None
    headers = {"Accept": "application/json"}
    if body is not None:
        payload = json.dumps(body, ensure_ascii=False).encode("utf-8")
        headers["Content-Type"] = "application/json"
    request = Request(base_url + path, data=payload, headers=headers, method=method)
    try:
        with urlopen(request, timeout=5) as response:
            raw = response.read().decode("utf-8")
    except HTTPError as error:
        raw = error.read().decode("utf-8", errors="replace")
        try:
            detail = json.loads(raw)
        except json.JSONDecodeError:
            detail = raw
        raise ReplayError(f"local API returned HTTP {error.code}: {detail}") from error
    except URLError as error:
        raise ReplayError(f"local API is unavailable: {error.reason}") from error
    try:
        parsed = json.loads(raw)
    except json.JSONDecodeError as error:
        raise ReplayError("local API returned invalid JSON") from error
    if not isinstance(parsed, dict):
        raise ReplayError("local API returned a non-object JSON response")
    if parsed.get("apiVersion") != 1:
        raise ReplayError("local API returned an unsupported apiVersion")
    return parsed


def _print_dry_run(path: str, body: dict[str, object]) -> None:
    print(json.dumps({"method": "POST", "path": path, "body": body}, ensure_ascii=False))


def replay(
    base_url: str,
    events: Sequence[Event],
    *,
    game_id: str,
    session_id: str | None,
    round_number: int,
    substitution_frames: int,
    frame_step_ms: int,
    speed: float,
    no_wait: bool,
    dry_run: bool,
) -> str | None:
    frames = build_observations(events, round_number, substitution_frames, frame_step_ms)
    if not frames:
        raise ReplayError("CSV contains no events")
    if speed < 0:
        raise ReplayError("speed must be non-negative")

    if session_id is None:
        if dry_run:
            session_id = "<session-id-from-create>"
            _print_dry_run("/sessions", {"gameId": game_id})
        else:
            created = _request(base_url, "/sessions", "POST", {"gameId": game_id})
            session_id = str(created.get("sessionId", ""))
            if not session_id:
                raise ReplayError("create session response has no sessionId")
            print(f"created session {session_id}")

    previous_time: int | None = None
    for frame in frames:
        if previous_time is not None and not no_wait and speed > 0:
            delay_ms = max(0, frame.time_ms - previous_time)
            time.sleep(delay_ms / 1000 / speed)
        previous_time = frame.time_ms
        path = f"/sessions/{session_id}/observations"
        if dry_run:
            _print_dry_run(path, frame.payload)
            continue
        response = _request(base_url, path, "POST", frame.payload)
        if not isinstance(response.get("substitutionDecision"), str) \
                or not isinstance(response.get("chakraDecision"), str) \
                or not isinstance(response.get("snapshot"), dict):
            raise ReplayError("local observation response is missing contract fields")
        print(
            f"{frame.time_ms:>8}ms {frame.source_event:<14} "
            f"substitution={response.get('substitutionDecision', '?')} "
            f"chakra={response.get('chakraDecision', '?')}"
        )
    return session_id


def _self_test() -> None:
    events = [
        Event(1000, "opponent_seen", "忍者A", None, 0.96),
        Event(1101, "hit"),
        Event(1102, "effect_occlusion"),
        Event(1100, "substitution", "忍者A", None, 0.95),
        Event(1200, "chakra_sample", "忍者A", 0.72, 0.91),
    ]
    frames = build_observations(events)
    assert len(frames) == 4
    assert frames[1].payload["substitutionConfidence"] == 0.95
    assert frames[2].payload["substitutionConfidence"] == 0.95
    assert frames[3].payload["chakra"] == {"fillRatio": 0.72, "confidence": 0.91}
    assert frames[0].payload["chakra"] is None
    assert validate_local_base_url(DEFAULT_BASE_URL) == DEFAULT_BASE_URL
    try:
        validate_local_base_url("https://example.com/api/v1")
    except ReplayError:
        pass
    else:
        raise AssertionError("remote base URL was accepted")
    for invalid in ("http://127.0.0.1:18766", "http://user:pass@127.0.0.1:18766/api/v1",
                    "http://127.0.0.1:bad/api/v1"):
        try:
            validate_local_base_url(invalid)
        except ReplayError:
            pass
        else:
            raise AssertionError(f"invalid base URL was accepted: {invalid}")
    print("self-test: ok")


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--labels", type=Path, help="prediction CSV in the local B-04 format")
    parser.add_argument("--base-url", default=DEFAULT_BASE_URL, help="localhost API base URL")
    parser.add_argument("--game-id", default="huoying")
    parser.add_argument("--session-id", help="reuse an existing v1 session")
    parser.add_argument("--round", type=int, default=1, dest="round_number")
    parser.add_argument("--substitution-frames", type=int, default=2)
    parser.add_argument("--frame-step-ms", type=int, default=DEFAULT_FRAME_STEP_MS)
    parser.add_argument("--speed", type=float, default=0.0,
                        help="replay speed, with 1.0 matching CSV timing and 0 disabling waits")
    parser.add_argument("--no-wait", action="store_true", help="send frames without timing waits")
    parser.add_argument("--dry-run", action="store_true", help="print requests without contacting the API")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args(argv)
    if args.self_test:
        _self_test()
        return 0
    if args.labels is None:
        parser.error("--labels is required unless --self-test is used")
    try:
        base_url = validate_local_base_url(args.base_url)
        events = load_events(args.labels)
        replay(
            base_url,
            events,
            game_id=args.game_id,
            session_id=args.session_id,
            round_number=args.round_number,
            substitution_frames=args.substitution_frames,
            frame_step_ms=args.frame_step_ms,
            speed=args.speed,
            no_wait=args.no_wait,
            dry_run=args.dry_run,
        )
    except (CsvFormatError, ReplayError) as error:
        print(f"error: {error}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
