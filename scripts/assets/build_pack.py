#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-or-later
# SPDX-FileCopyrightText: 2026 CipCit contributors
"""Builds the asset pack: what the app's browsers read from a `pack` folder.

    python scripts/assets/build_pack.py --out build/cipcit-pack
    python scripts/assets/build_pack.py --out build/cipcit-pack --zip build/cipcit-pack.zip
    python scripts/assets/build_pack.py --android build/android-assets

Needs numpy and an ffmpeg with libvorbis on the PATH. Fonts and emoji are
downloaded from the pinned addresses in assets/cipcit-pack/fetch.json and
checked against their SHA-256; `--offline` leaves them out.

The app finds the pack through CIPCIT_PACK, then <data folder>/pack, then
cipcit-pack beside the executable.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import shutil
import sys
import urllib.request
import zipfile
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path, PurePosixPath

import dsp
import gen_effects
import gen_luts
import gen_music
import gen_sfx
import gen_stickers
import gen_text
from common import COMMITTED, sha256_file, slug, write_json, write_text

PARTS = ("sfx", "music", "fetch", "luts", "effects", "text", "stickers")
LICENCES = {"CC0-1.0", "OFL-1.1", "Apache-2.0", "MIT", "CC-BY-4.0"}
HOSTS = ("https://raw.githubusercontent.com/google/fonts/",
         "https://raw.githubusercontent.com/jdecked/twemoji/",
         "https://raw.githubusercontent.com/microsoft/fluentui-emoji/")
AUTHOR_LINE = "CipCit contributors"


# ── sound ───────────────────────────────────────────────────────────────

_specs: dict[str, dict] = {}


def _spec(kind: str, ident: str) -> dict:
    if not _specs:
        for maker in (gen_sfx, gen_music):
            for spec in maker.specs():
                _specs[spec["id"]] = spec
    return _specs[ident]


def render_sound(job: tuple[str, str, str]) -> dict:
    """One sound to `<folder>/<id>.ogg`, and its manifest entry. Top level
    so a worker process can run it."""
    kind, ident, folder = job
    spec = _spec(kind, ident)
    maker = gen_music if kind == "music" else gen_sfx
    samples = maker.render(spec)
    if kind == "sfx":
        samples = dsp.finish(samples, trim=spec["category"] != "Ambience",
                             fade_out=0.0 if spec["category"] == "Ambience" else 0.01)
    path = Path(folder) / f"{ident}.ogg"
    dsp.encode(samples, path, 4.0 if kind == "music" else 5.0)
    return {
        "id": ident,
        "name": spec["name"],
        "category": spec["category"],
        "file": path.name,
        "duration": round(samples.shape[-1] / dsp.SR, 3),
        "bytes": path.stat().st_size,
        "license": "CC0-1.0",
        "source": f"scripts/assets/gen_{kind}.py",
        "author": AUTHOR_LINE,
        "sha256": sha256_file(path),
    }


def render_sounds(jobs: list[tuple[str, str, str]], workers: int) -> list[dict]:
    if workers <= 1:
        return [render_sound(job) for job in jobs]
    with ProcessPoolExecutor(max_workers=workers) as pool:
        return list(pool.map(render_sound, jobs, chunksize=2))


# ── fetched files ───────────────────────────────────────────────────────


def read_fetch() -> dict:
    return json.loads((COMMITTED / "fetch.json").read_text(encoding="utf-8"))


def check_entry(entry: dict) -> None:
    """Refuses an entry that could write outside the pack, comes from an
    address that is not one of the three sources, or carries a licence the
    pack does not take."""
    path = PurePosixPath(entry["path"])
    if path.is_absolute() or ".." in path.parts or "\\" in entry["path"] or ":" in entry["path"]:
        raise ValueError(f"unsafe path {entry['path']!r}")
    if not entry["url"].startswith(HOSTS):
        raise ValueError(f"unexpected source {entry['url']}")
    if entry["license"] not in LICENCES:
        raise ValueError(f"licence {entry['license']} is not one the pack takes")


def fetch(entry: dict, cache: Path) -> Path:
    """The file, from the cache or the network, only if its hash is right."""
    check_entry(entry)
    cached = cache / entry["sha256"]
    if cached.is_file() and sha256_file(cached) == entry["sha256"]:
        return cached
    request = urllib.request.Request(entry["url"], headers={"User-Agent": "cipcit-pack-builder"})
    with urllib.request.urlopen(request, timeout=60) as response:
        body = response.read(entry["bytes"] + 1)
    digest = hashlib.sha256(body).hexdigest()
    if len(body) != entry["bytes"] or digest != entry["sha256"]:
        raise ValueError(f"{entry['url']}: expected {entry['sha256']}, got {digest}")
    cache.mkdir(parents=True, exist_ok=True)
    part = cached.with_suffix(".part")
    part.write_bytes(body)
    part.replace(cached)
    return cached


def emoji_stickers(out: Path, files: list[dict]) -> list[dict]:
    """The fetched emoji as sticker entries."""
    made = []
    for entry in files:
        if entry["kind"] != "emoji":
            continue
        source = out / entry["path"]
        if not source.is_file():
            continue
        category = "Emoji" if entry["set"] == "Twemoji" else "Emoji 3D"
        file = f"{slug(category)}/{source.name}"
        target = out / "stickers" / file
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.move(source, target)
        made.append({"id": f"{slug(entry['set'])}-{slug(source.stem)}", "name": entry["name"],
                     "category": category, "file": file, "license": entry["license"], "author": entry["set"]})
    return made


# ── the build ───────────────────────────────────────────────────────────


def build(out: Path, only: set[str], cache: Path, workers: int, offline: bool) -> dict:
    out.mkdir(parents=True, exist_ok=True)
    counts: dict[str, dict[str, int]] = {}

    def count(label: str, entries: list[dict], key: str = "category") -> None:
        tally = counts.setdefault(label, {})
        for entry in entries:
            tally[entry[key]] = tally.get(entry[key], 0) + 1

    jobs = []
    for kind, maker in (("sfx", gen_sfx), ("music", gen_music)):
        if kind in only:
            jobs += [(kind, spec["id"], str(out / "audio")) for spec in maker.specs()]
    if jobs:
        print(f"rendering {len(jobs)} sounds on {workers} processes")
        sounds = render_sounds(jobs, workers)
        write_json(out / "audio" / "manifest.json", {"version": 1, "sounds": sounds})
        count("sounds", sounds)

    fonts: dict[str, str] = {}
    files = read_fetch()["files"]
    if "fetch" in only and not offline:
        print(f"fetching {len(files)} files")
        for entry in files:
            target = out / entry["path"]
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(fetch(entry, cache), target)
        fonts = {e["family"]: Path(e["path"]).name for e in files if e["kind"] == "font"}
        count("fonts", [{"category": e["license"]} for e in files if e["kind"] == "font"])

    if "luts" in only:
        count("filters", gen_luts.build(out / "effects"))
    if "effects" in only:
        made = gen_effects.build(out / "effects")
        count("transitions", [m for m in made if m["kind"] == "transition"])
        count("video effects", [m for m in made if m["kind"] == "effect"])
    if "text" in only:
        count("text presets", gen_text.build(out / "text-presets", fonts), "group")
    if "stickers" in only:
        stickers = [{**s, "license": "CC0-1.0", "author": AUTHOR_LINE}
                    for s in gen_stickers.build(out / "stickers")]
        stickers += emoji_stickers(out, files)
        for name, source in (("twemoji-LICENSE-GRAPHICS.txt", "emoji/twemoji/LICENSE-GRAPHICS.txt"),
                             ("fluent-emoji-LICENSE.txt", "emoji/fluent/LICENSE.txt")):
            if (out / source).is_file():
                (out / "licenses").mkdir(exist_ok=True)
                shutil.move(out / source, out / "licenses" / name)
        shutil.rmtree(out / "emoji", ignore_errors=True)
        write_json(out / "stickers" / "manifest.json", {"version": 1, "stickers": stickers})
        count("stickers", stickers)

    for name in ("LICENSES.md", "CC0-1.0.txt"):
        source = COMMITTED / name
        if source.is_file():
            write_text(out / name, source.read_text(encoding="utf-8"))
    summary = {"format": 1, "name": "cipcit-pack", "counts": counts}
    write_json(out / "pack.json", summary)
    return summary


def android_subset(assets: Path, per_category: int, workers: int) -> int:
    """The sounds an APK carries, under `<assets>/pack-audio`: up to
    `per_category` of each effect category and three tracks of each music style."""
    folder = assets / "pack-audio"
    picked: list[tuple[str, str, str]] = []
    categories: dict[str, list[str]] = {}
    for spec in gen_sfx.specs():
        categories.setdefault(spec["category"], []).append(spec["id"])
    for name, ids in categories.items():
        if name == "Ambience":  # ten seconds each: the heavy end
            ids = ids[::3]
        step = max(1, len(ids) // per_category)
        picked += [("sfx", ident, str(folder)) for ident in ids[::step][:per_category]]
    picked += [("music", spec["id"], str(folder)) for spec in gen_music.specs() if spec["index"] < 3]
    sounds = render_sounds(picked, workers)
    write_json(folder / "manifest.json", {"version": 1, "sounds": sounds})
    return len(sounds)


def android_filters(assets: Path) -> int:
    """Every colour look an APK carries, under `<assets>/pack-filters`: the
    same table the desktop's `.cube` holds, as one byte per channel."""
    folder = assets / "pack-filters"
    folder.mkdir(parents=True, exist_ok=True)
    made = []
    for spec in gen_luts.specs():
        table = gen_luts.table(spec["look"]).reshape(-1)  # red changes fastest
        (folder / f"{spec['id']}.lut").write_bytes(bytes(int(value * 255 + 0.5) for value in table))
        made.append({"id": spec["id"], "name": spec["name"], "category": spec["category"],
                     "file": f"{spec['id']}.lut"})
    write_json(folder / "manifest.json", {"version": 1, "filters": made})
    return len(made)


def android_stickers(assets: Path, cache: Path) -> int:
    """The emoji an APK carries as stickers, under `<assets>/pack-stickers`:
    the PNG set only, since Android draws no SVG of its own."""
    folder = assets / "pack-stickers"
    folder.mkdir(parents=True, exist_ok=True)
    made = []
    for entry in read_fetch()["files"]:
        if entry["kind"] == "emoji" and entry["path"].endswith(".png"):
            name = PurePosixPath(entry["path"]).name
            shutil.copyfile(fetch(entry, cache), folder / name)
            made.append({"id": slug(PurePosixPath(name).stem), "name": entry["name"], "file": name})
        elif entry["path"] == "emoji/fluent/LICENSE.txt":
            shutil.copyfile(fetch(entry, cache), folder / "LICENSE.txt")
    write_json(folder / "manifest.json", {"version": 1, "stickers": made})
    return len(made)


def android_fonts(assets: Path, cache: Path) -> int:
    """The pack's fonts under `<assets>/pack-fonts`, each with its licence."""
    folder = assets / "pack-fonts"
    (folder / "licenses").mkdir(parents=True, exist_ok=True)
    made = []
    for entry in read_fetch()["files"]:
        name = PurePosixPath(entry["path"]).name
        if entry["kind"] == "font":
            shutil.copyfile(fetch(entry, cache), folder / name)
            made.append({"id": slug(entry["family"]), "name": entry["family"], "file": name})
        elif entry["kind"] == "license" and entry["path"].startswith("fonts/licenses/"):
            shutil.copyfile(fetch(entry, cache), folder / "licenses" / name)
    write_json(folder / "manifest.json", {"version": 1, "fonts": made})
    return len(made)


def zip_pack(out: Path, archive: Path) -> None:
    """The pack as one file with fixed times and order, so a rebuild of the
    same sources is the same bytes."""
    archive.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(archive, "w") as bundle:
        for path in sorted(p for p in out.rglob("*") if p.is_file()):
            info = zipfile.ZipInfo("pack/" + path.relative_to(out).as_posix(), (1980, 1, 1, 0, 0, 0))
            packed = path.suffix in (".ogg", ".png")
            info.compress_type = zipfile.ZIP_STORED if packed else zipfile.ZIP_DEFLATED
            bundle.writestr(info, path.read_bytes())


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--out", type=Path, help="the pack folder to write")
    parser.add_argument("--only", default=",".join(PARTS), help=f"some of {','.join(PARTS)}")
    parser.add_argument("--zip", type=Path, help="also pack --out into this archive")
    parser.add_argument("--android", type=Path,
                        help="write the APK's sounds, filters, stickers and fonts into this assets folder")
    parser.add_argument("--android-per-category", type=int, default=1000)
    parser.add_argument("--cache", type=Path, help="downloads kept between builds (default <out>.cache)")
    parser.add_argument("--jobs", type=int, default=min(4, os.cpu_count() or 1))
    parser.add_argument("--offline", action="store_true", help="download nothing")
    args = parser.parse_args()
    if not args.out and not args.android:
        parser.error("give --out, --android, or both")
    only = set(args.only.split(","))
    if only - set(PARTS):
        parser.error(f"unknown part: {', '.join(only - set(PARTS))}")
    if (args.android or only & {"sfx", "music"}) and not shutil.which("ffmpeg"):
        parser.error("ffmpeg is not on the PATH")
    if args.out:
        cache = args.cache or args.out.with_name(args.out.name + ".cache")
        summary = build(args.out, only, cache, args.jobs, args.offline)
        for label, tally in summary["counts"].items():
            print(f"{label}: {sum(tally.values())}")
        if args.zip:
            zip_pack(args.out, args.zip)
    if args.android:
        print(f"android sounds: {android_subset(args.android, args.android_per_category, args.jobs)}")
        print(f"android filters: {android_filters(args.android)}")
        if not args.offline:
            cache = args.cache or args.android.with_name(args.android.name + ".cache")
            print(f"android stickers: {android_stickers(args.android, cache)}")
            print(f"android fonts: {android_fonts(args.android, cache)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
