#!/usr/bin/env python3
"""CapCut parity score per platform, computed from inventory.json.

verified=1, wired=0.7, partial=0.35, missing=0. Blocked features are left out
of the percentage and counted beside it, never hidden. "with blocked" is the
same total with every blocked feature counted as 0.

    python docs/parity/score.py            # summary
    python docs/parity/score.py --areas    # plus a per-area table
"""
import json
import sys
from pathlib import Path

POINTS = {"verified": 1.0, "wired": 0.7, "partial": 0.35, "missing": 0.0}
PLATFORMS = ("desktop", "android", "ios")


def score(items, platform):
    counts = {status: 0 for status in (*POINTS, "blocked")}
    for item in items:
        counts[item[platform]["status"]] += 1
    scored = [i for i in items if i[platform]["status"] != "blocked"]
    total = sum(POINTS[i[platform]["status"]] for i in scored)
    return {
        "percent": 100 * total / len(scored) if scored else 0.0,
        "with_blocked": 100 * total / len(items) if items else 0.0,
        "verified_only": 100 * counts["verified"] / len(scored) if scored else 0.0,
        "counts": counts,
    }


def main():
    items = json.loads(Path(__file__).with_name("inventory.json").read_text(encoding="utf-8"))
    bad = [i["id"] for i in items for p in PLATFORMS
           if i[p]["status"] not in POINTS and i[p]["status"] != "blocked"]
    if bad:
        sys.exit(f"unknown status in: {sorted(set(bad))}")

    groups = [("all features", items), ("priority 1 only", [i for i in items if i["priority"] == 1])]
    for title, group in groups:
        print(f"\n{title} ({len(group)})")
        print(f"{'platform':9} {'score':>7} {'with blocked':>13} {'verified':>9}   V / W / P / M / B")
        for platform in PLATFORMS:
            s = score(group, platform)
            c = s["counts"]
            print(f"{platform:9} {s['percent']:6.1f}% {s['with_blocked']:12.1f}% {s['verified_only']:8.1f}%   "
                  f"{c['verified']} / {c['wired']} / {c['partial']} / {c['missing']} / {c['blocked']}")

    build = next((i for i in items if i["id"] == "plat-build"), None)
    for platform in PLATFORMS:
        if build and build[platform]["status"] == "missing":
            print(f"\nWARNING: {platform} has no successful build on record, so its score describes "
                  f"source code only; nothing is proven to run.")

    if "--areas" in sys.argv:
        print(f"\n{'area':12} {'n':>3} " + " ".join(f"{p:>8}" for p in PLATFORMS))
        for area in dict.fromkeys(i["area"] for i in items):
            group = [i for i in items if i["area"] == area]
            cells = []
            for platform in PLATFORMS:
                s = score(group, platform)
                cells.append("blocked" if s["counts"]["blocked"] == len(group) else f"{s['percent']:.0f}%")
            print(f"{area:12} {len(group):3} " + " ".join(f"{c:>8}" for c in cells))


if __name__ == "__main__":
    main()
