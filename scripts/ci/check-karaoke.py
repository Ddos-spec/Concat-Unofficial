#!/usr/bin/env python3
"""Verify saved karaoke splits and cumulative spoken-word highlights.

    check-karaoke.py PROJECT_DIR [--whisper-log WHISPER_LOG]

The demo uses deliberately uneven speech timestamps. The real Whisper fixture
uses the exact words and timestamps emitted by concat-speech's inference test.
Neither a proportional letter split nor a nonempty unrelated style run passes.
"""
import argparse
import json
import math
import re
import sys
from pathlib import Path

EXPECTED = [0.0, 0.4, 1.0, 3.0, 3.4, 5.0]
WORDS = ["one", "two", "three", "four", "five", "six"]
TOLERANCE = 0.08  # frame rounding at 24 to 30 fps, plus the split's own edge
HIGHLIGHT = "#ffd60a"
WORD = re.compile(r"^word\s+([0-9]+(?:\.[0-9]+)?)-([0-9]+(?:\.[0-9]+)?)\s+(\S.*)$")


def finite_number(value, label):
    if isinstance(value, bool) or not isinstance(value, (int, float)) or not math.isfinite(value):
        raise ValueError(f"{label} must be finite")
    return float(value)


def expected_words(log):
    if log is None:
        return EXPECTED, WORDS, 5.99
    starts, words, ends = [], [], []
    with Path(log).open(encoding="utf-8") as stream:
        for line in stream:
            if not line.startswith("word ") and not line.startswith("word\t"):
                continue
            match = WORD.fullmatch(line.rstrip("\r\n"))
            if not match:
                raise ValueError("malformed Whisper word timestamp")
            start = finite_number(float(match[1]), "word start")
            end = finite_number(float(match[2]), "word end")
            word = match[3].strip()
            if end < start or (starts and start < starts[-1]) or not word:
                raise ValueError("invalid/non-monotonic Whisper word timestamps")
            starts.append(start)
            ends.append(end)
            words.append(word)
    if len(words) < 2:
        raise ValueError("Whisper log must contain at least two timed words")
    return starts, words, max(ends) + TOLERANCE


def read_document(root):
    root = Path(root)
    # The host saves atomically to concat.json; never accept a stale backup
    # instead of the canonical document if that document exists.
    canonical = root / "concat.json" if root.is_dir() else root
    if canonical.is_file():
        candidates = [canonical]
    else:
        candidates = sorted(p for p in root.rglob("*") if p.is_file() and p.suffix in {".json", ".concat"})
    docs = []
    for path in candidates:
        try:
            with path.open(encoding="utf-8") as stream:
                data = json.load(stream)
        except (OSError, UnicodeError, json.JSONDecodeError):
            if path == canonical:
                raise
            continue
        node = data.get("project", data) if isinstance(data, dict) else None
        if isinstance(node, dict) and isinstance(node.get("timelines"), list):
            docs.append(node)
    if len(docs) != 1:
        raise ValueError(f"expected exactly one project document, found {len(docs)}")
    return docs[0]


def highlight_spans(style, content_length):
    runs = style.get("runs")
    if not isinstance(runs, list) or not runs:
        raise ValueError("karaoke piece lights nothing")
    spans = []
    for run in runs:
        if not isinstance(run, dict):
            raise ValueError("malformed text style run")
        start, end = run.get("start"), run.get("end")
        if type(start) is not int or type(end) is not int or not 0 <= start < end <= content_length:
            raise ValueError("text style run is outside character bounds")
        color = run.get("color")
        if isinstance(color, str) and color.lower() in {HIGHLIGHT, HIGHLIGHT + "ff"}:
            spans.append((start, end))
    merged = []
    for start, end in sorted(spans):
        if merged and start <= merged[-1][1]:
            merged[-1] = (merged[-1][0], max(end, merged[-1][1]))
        else:
            merged.append((start, end))
    return merged


def verify(doc, expected, words, clip_end):
    content = " ".join(words)
    ends = []
    cursor = 0
    for word in words:
        cursor += len(word)
        ends.append(cursor)
        cursor += 1
    clips = []
    for timeline in doc["timelines"]:
        for clip in timeline.get("clips", []):
            if clip.get("kind") != "text":
                continue
            start = finite_number(clip.get("start"), "clip start")
            if start < clip_end:
                clips.append((start, clip))
    clips.sort(key=lambda row: row[0])
    starts = [row[0] for row in clips]
    print("karaoke pieces start at:", [round(start, 3) for start in starts])
    print("expected (spoken times):", expected)
    if len(clips) != len(expected):
        raise ValueError(f"{len(clips)} pieces, wanted {len(expected)}")
    for index, ((start, clip), wanted, end) in enumerate(zip(clips, expected, ends)):
        if abs(start - wanted) > TOLERANCE:
            raise ValueError(f"piece {index}: start {start}, wanted {wanted}")
        if index and start <= starts[index - 1]:
            raise ValueError(f"piece {index}: start not strictly increasing")
        style = clip.get("text")
        if not isinstance(style, dict) or style.get("content") != content:
            raise ValueError(f"piece {index}: caption content changed")
        if highlight_spans(style, len(content)) != [(0, end)]:
            raise ValueError(f"piece {index}: expected cumulative yellow highlight [0, {end})")
    print("OK: karaoke cut at the times the words were said and lights the correct words")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("project")
    parser.add_argument("--whisper-log", help="expected word boundaries from real Whisper output")
    args = parser.parse_args()
    try:
        expected, words, clip_end = expected_words(args.whisper_log)
        verify(read_document(args.project), expected, words, clip_end)
    except (OSError, UnicodeError, ValueError, TypeError, KeyError, AttributeError) as error:
        print(f"FAIL: {error}")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
