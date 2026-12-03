#!/usr/bin/env python3
"""Render real RGB frames through the editor's preview/export compositor.

    hsl-render.py CLI WORKDIR SHOTS_MP4

The input is the existing CI clip: red, green and blue, two seconds each.
Each primary band's saturation is tested independently against the same
unedited baseline. The other two colours must remain unchanged. All eight
bands and all 24 individual knobs are additionally covered by GPU probes.
"""
import json
from pathlib import Path
import re
import subprocess
import sys
import threading

BANDS = ("red", "green", "blue")
TIMES = {"red": 1.0, "green": 3.0, "blue": 5.0}


def centre(path):
    done = subprocess.run(
        ["convert", str(path), "-crop", "1x1+960+540", "+repage", "-depth", "8", "txt:-"],
        capture_output=True, text=True, check=True, timeout=30,
    )
    found = re.search(r"\((\d+),\s*(\d+),\s*(\d+)(?:,|\))", done.stdout)
    if not found:
        raise SystemExit(f"could not read a pixel of {path}: {done.stdout!r} {done.stderr!r}")
    pixel = tuple(int(v) for v in found.groups())
    if any(not 0 <= channel <= 255 for channel in pixel):
        raise SystemExit(f"invalid 8-bit pixel of {path}: {pixel}")
    return pixel


def channel_delta(left, right):
    return max(abs(a - b) for a, b in zip(left, right))


def check_band(baseline, rendered, band):
    """The targeted colour becomes non-black grey; other colours stay intact."""
    ok = True
    for colour in BANDS:
        before, after = baseline[colour], rendered[colour]
        primary = BANDS.index(colour)
        saturated = all(before[primary] > before[i] + 60 for i in range(3) if i != primary)
        delta = channel_delta(before, after)
        if colour == band:
            passed = (saturated and max(after) - min(after) < 25
                      and max(after) > 5 and delta > 30)
        else:
            passed = saturated and delta <= 10
        print(f"{band}_sat=-100, {colour}: rgb{before} -> rgb{after}; "
              f"delta={delta}; {'PASS' if passed else 'FAIL'}")
        ok = passed and ok
    return ok


def main() -> int:
    cli, work, shots = sys.argv[1:4]
    project = f"{work}/hslproj"
    with subprocess.Popen([cli, "api"], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                          text=True, bufsize=1) as proc:
        # Bound the whole RPC session, including a stalled stdout readline.
        deadline = threading.Timer(600, proc.kill)
        deadline.daemon = True
        deadline.start()

        def call(request):
            proc.stdin.write(json.dumps(request) + "\n")
            proc.stdin.flush()
            line = proc.stdout.readline()
            if not line:
                raise SystemExit(f"{request['method']}: editor API closed without a response")
            reply = json.loads(line)
            if "error" in reply and reply["error"]:
                raise SystemExit(f"{request['method']} failed: {reply['error']}")
            return reply.get("result", {})

        def preview(colour, filename):
            path = Path(work) / filename
            # Never accept an image left by an earlier CI attempt.
            path.unlink(missing_ok=True)
            call({"method": "preview.frame", "path": project,
                  "time": TIMES[colour], "output": str(path)})
            return centre(path)

        def set_effect(band, enabled=True):
            call({"method": "edit.apply", "path": project, "command": {
                "op": "updateClip", "clipId": clip,
                "patch": {"videoEffects": [
                    {"id": "concat.hsl", "params": {f"{band}_sat": -100.0},
                     "enabled": enabled}
                ]}}})

        try:
            call({"method": "project.create", "location": work, "name": "hslproj"})
            call({"method": "media.import", "path": project, "file": shots})
            added = call({"method": "edit.apply", "path": project,
                          "command": {"op": "addClipAtFirstFree", "mediaId": "m1", "start": 0}})
            clip = added["createdId"]
            baseline = {
                colour: preview(colour, "hsl-before.png" if colour == "green"
                                else f"hsl-{colour}-before.png")
                for colour in BANDS
            }
            ok = True
            for band in ("green", "red", "blue"):
                set_effect(band)
                rendered = {}
                for colour in BANDS:
                    # Keep the existing CI artifact paths for the original green test.
                    if band == "green" and colour == "green":
                        filename = "hsl-after.png"
                    elif band == "green" and colour == "red":
                        filename = "hsl-red-after.png"
                    else:
                        filename = f"hsl-{band}-on-{colour}.png"
                    rendered[colour] = preview(colour, filename)
                ok = check_band(baseline, rendered, band) and ok
            set_effect("blue", enabled=False)
            for colour in BANDS:
                after = preview(colour, f"hsl-disabled-{colour}.png")
                delta = channel_delta(baseline[colour], after)
                print(f"disabled HSL, {colour}: maximum channel change {delta}")
                ok = delta <= 10 and ok
            proc.stdin.close()
            if proc.wait(timeout=60) != 0:
                raise SystemExit("editor API process exited unsuccessfully")
        finally:
            deadline.cancel()
            deadline.join()
            if proc.poll() is None:
                proc.kill()
                proc.wait()

    print("HSL effect: all primary bands and bypass verified" if ok else "HSL effect: UNEXPECTED")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
