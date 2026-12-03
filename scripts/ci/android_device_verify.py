#!/usr/bin/env python3
"""Validate an explicitly exported Android fixture and compare captured screen pairs.

The operator selects the actual fixture, screens and expected duration.
This script never opens the device gallery or labels visual similarity as
proof of geometry parity; the resulting report is evidence for review.
"""
import argparse
import json
import math
from pathlib import Path
import subprocess
import sys
import xml.etree.ElementTree as ET


def probe(path, expected_duration, expected_fps=None):
    result = subprocess.run(
        ["ffprobe", "-v", "error", "-show_streams", "-show_format", "-of", "json", str(path)],
        check=True, capture_output=True, text=True, timeout=60,
    )
    data = json.loads(result.stdout)
    streams = data["streams"]
    videos = [s for s in streams if s.get("codec_type") == "video"]
    audios = [s for s in streams if s.get("codec_type") == "audio"]
    if len(videos) != 1 or len(audios) < 1:
        raise ValueError("expected one video stream and at least one audio stream")
    video = videos[0]
    if video.get("codec_name") != "h264" or not all(s.get("codec_name") == "aac" for s in audios):
        raise ValueError("expected H.264 and AAC")
    duration = float(data["format"]["duration"])
    if not math.isfinite(duration) or duration <= 0 or abs(duration - expected_duration) >= .15:
        raise ValueError(f"export duration {duration} differs from {expected_duration} by >= 0.15s")
    audio_duration = [float(s.get("duration", duration)) for s in audios]
    if any(not math.isfinite(d) or d <= 0 or abs(d - duration) >= .15 for d in audio_duration):
        raise ValueError("audio stream duration does not match container")
    num, den = map(int, video["avg_frame_rate"].split("/"))
    if den <= 0 or num <= 0:
        raise ValueError("invalid output frame rate")
    fps = num / den
    if expected_fps is not None and abs(fps - expected_fps) > .1:
        raise ValueError(f"frame rate {fps} differs from {expected_fps}")
    return {"duration": duration, "fps": fps, "width": video["width"], "height": video["height"],
            "video_codec": video["codec_name"], "audio_codecs": [s["codec_name"] for s in audios],
            "audio_durations": audio_duration, "bit_rate": data["format"].get("bit_rate")}


def branding(res):
    ns = "{http://schemas.android.com/apk/res/android}"
    background = ET.parse(res / "drawable/ic_launcher_background.xml").getroot()
    colors = [p.get(ns + "fillColor", "").upper() for p in background.findall("path")]
    if not colors or any(c not in {"#0D0E15", "#000000"} for c in colors):
        raise ValueError("adaptive background violates official branding")
    for name in ("ic_launcher.xml", "ic_launcher_round.xml"):
        root = ET.parse(res / "mipmap-anydpi-v26" / name).getroot()
        if root.find("foreground").get(ns + "drawable") != "@mipmap/ic_launcher_foreground":
            raise ValueError(f"{name} does not reference generated cat foreground")
    from PIL import Image
    verified = []
    for density in ("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"):
        for name in ("ic_launcher.png", "ic_launcher_round.png", "ic_launcher_foreground.png"):
            path = res / ("mipmap-" + density) / name
            with Image.open(path) as image:
                pixels = list(image.convert("RGBA").getdata())
            white = sum(a >= 240 and min(r, g, b) >= 240 for r, g, b, a in pixels)
            black = sum(a >= 240 and (r, g, b) in {(13, 14, 21), (0, 0, 0)} for r, g, b, a in pixels)
            if white < 10 or ("foreground" not in name and black < 10):
                raise ValueError(f"missing white foreground or dark background in {path.name}")
            verified.append(str(path))
    return verified


def compare(reference, capture):
    from PIL import Image, ImageChops, ImageStat
    with Image.open(reference) as ref, Image.open(capture) as shot:
        ref = ref.convert("RGB")
        shot = shot.convert("RGB")
        if ref.size != shot.size:
            raise ValueError(f"screen size mismatch {ref.size} vs {shot.size}; no silent rescaling")
        diff = ImageChops.difference(ref, shot)
        mean = ImageStat.Stat(diff).mean
    return {"reference": str(reference), "capture": str(capture), "mean_rgb_absolute_delta": mean}


def capture(serial, destination):
    # Explicit current screen only; the operator first opens the synthetic fixture.
    result = subprocess.run(["adb", "-s", serial, "exec-out", "screencap", "-p"],
                            check=True, capture_output=True, timeout=30)
    if not result.stdout.startswith(b"\x89PNG\r\n\x1a\n") or len(result.stdout) > 64 * 1024 * 1024:
        raise ValueError("invalid screenshot")
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_bytes(result.stdout)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--export", type=Path, required=True)
    parser.add_argument("--duration", type=float, required=True)
    parser.add_argument("--fps", type=float)
    parser.add_argument("--res", type=Path, required=True)
    parser.add_argument("--pair", nargs=2, action="append", default=[], metavar=("REFERENCE", "CAPTURE"))
    parser.add_argument("--capture", type=Path, help="capture currently displayed synthetic test screen")
    parser.add_argument("--serial", default="1300870518010500")
    parser.add_argument("--report", type=Path, required=True)
    args = parser.parse_args()
    if not math.isfinite(args.duration) or args.duration <= 0:
        parser.error("positive finite duration required")
    if args.fps is not None and (not math.isfinite(args.fps) or args.fps <= 0):
        parser.error("positive finite frame rate required")
    try:
        if args.capture:
            capture(args.serial, args.capture)
        report = {"export": probe(args.export, args.duration, args.fps),
                  "branding_files": branding(args.res),
                  "screen_pairs": [compare(Path(a), Path(b)) for a, b in args.pair],
                  "visual_review_required": True, "device_edit_execution_verified": False}
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
        print(json.dumps(report, indent=2))
        return 0
    except (OSError, ValueError, KeyError, AttributeError, subprocess.SubprocessError) as exc:
        print(f"verification failed: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
