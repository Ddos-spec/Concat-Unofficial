#!/usr/bin/env python3
"""Prepare a karaoke UI project from actual Whisper word timestamps.

Usage: make-whisper-karaoke-project.py CLI LOCATION SHOTS_MP4 MOVING_MP4 WHISPER_LOG

The log is emitted by concat-speech's real-audio Whisper test, not a timing
fixture. This script imports the original demo video clips and writes a text
clip whose spoken metadata comes directly from the log. It deliberately tests
the project/Karaoke UI path; caption-pane Segment-to-clip conversion requires
an additional end-to-end test.
"""
from __future__ import annotations

import json
import re
import subprocess
import sys
from pathlib import Path

WORD = re.compile(r"^word\s+([0-9]+(?:\.[0-9]+)?)-([0-9]+(?:\.[0-9]+)?)\s+(\S.*)$")


def read_words(path: Path) -> list[dict]:
    words = []
    for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        match = WORD.match(line)
        if not match:
            continue
        start, end = float(match.group(1)), float(match.group(2))
        if end < start or (words and start < words[-1]["start"]):
            raise ValueError("Whisper log has invalid/non-monotonic word timestamps")
        words.append({"start": start, "end": end, "text": match.group(3).strip()})
    if len(words) < 2:
        raise ValueError("Whisper log must contain at least two timed words")
    if words[-1]["end"] > 5.8:
        raise ValueError("speech exceeds the six-second visual fixture; use shorter speech")
    return words


def main() -> int:
    if len(sys.argv) != 6:
        raise SystemExit(__doc__)
    cli, location, shots, moving, log_path = sys.argv[1:]
    words = read_words(Path(log_path))
    project = str(Path(location) / "whisper-karaoke")
    first = words[0]["start"]
    relative = [{**word, "start": word["start"] - first, "end": word["end"] - first} for word in words]
    duration = min(5.9 - first, max(words[-1]["end"] - first + 0.3, 0.2))
    if duration <= words[-1]["start"] - first:
        raise ValueError("last timed word would fall outside the caption")

    proc = subprocess.Popen([cli, "api"], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                            stderr=subprocess.DEVNULL, text=True, bufsize=1)

    def call(request: dict) -> dict:
        assert proc.stdin is not None and proc.stdout is not None
        proc.stdin.write(json.dumps(request, ensure_ascii=False) + "\n")
        proc.stdin.flush()
        line = proc.stdout.readline()
        if not line:
            raise RuntimeError("Concat API closed without a response")
        response = json.loads(line)
        if response.get("error"):
            raise RuntimeError(f"{request['method']} failed: {response['error']}")
        return response.get("result", {})

    try:
        call({"method": "project.create", "location": location, "name": "whisper-karaoke"})
        for media in (shots, moving):
            call({"method": "media.import", "path": project, "file": media})
        for media_id, start in (("m1", 0), ("m2", 6)):
            call({"method": "edit.apply", "path": project,
                  "command": {"op": "addClipAtFirstFree", "mediaId": media_id, "start": start}})
        call({"method": "edit.apply", "path": project,
              "command": {"op": "addTextClip", "above": True, "start": first, "duration": duration,
                          "style": {"content": " ".join(w["text"] for w in words), "spoken": relative}}})
        call({"method": "project.save", "path": project})
        print(f"Saved {len(words)} actual Whisper word timestamps in {project}")
    finally:
        if proc.stdin:
            proc.stdin.close()
        try:
            code = proc.wait(timeout=30)
        except subprocess.TimeoutExpired:
            proc.kill()
            proc.wait()
            raise RuntimeError("Concat API did not exit")
        if code:
            raise RuntimeError(f"Concat API exited {code}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
