#!/usr/bin/env python3
"""Populate a CI cache with the exact, SHA-256-verified vision models."""
from __future__ import annotations

import argparse
import hashlib
from pathlib import Path
import tempfile
import time
try:
    import tomllib
except ModuleNotFoundError:
    try:
        import tomli as tomllib  # type: ignore[import-not-found]
    except ModuleNotFoundError:
        tomllib = None  # type: ignore[assignment]
import urllib.error
import urllib.request

ROOT = Path(__file__).resolve().parents[2]
IDS = {"cutout-object", "cutout-brush-encoder", "cutout-brush-decoder", "enhance-upscale"}


def load_models(manifest: Path) -> list[dict[str, str]]:
    if tomllib is not None:
        with manifest.open("rb") as fh:
            return tomllib.load(fh)["model"]
    rows: list[dict[str, str]] = []
    cur: dict[str, str] | None = None
    for raw in manifest.read_text(encoding="utf-8").splitlines():
        line = raw.split("#", 1)[0].strip()
        if not line:
            continue
        if line == "[[model]]":
            if cur is not None:
                rows.append(cur)
            cur = {}
        elif cur is not None and "=" in line:
            k, v = [p.strip() for p in line.split("=", 1)]
            if len(v) >= 2 and v[0] in ('"', "'") and v[-1] == v[0]:
                cur[k] = v[1:-1]
    if cur is not None:
        rows.append(cur)
    return rows


def valid(path: Path, digest: str) -> bool:
    if not path.is_file():
        return False
    sha = hashlib.sha256()
    with path.open("rb") as fh:
        for block in iter(lambda: fh.read(1024 * 1024), b""):
            sha.update(block)
    return sha.hexdigest() == digest


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    args = parser.parse_args()
    args.directory.mkdir(parents=True, exist_ok=True)
    rows = [r for r in load_models(ROOT / "models/manifest.toml") if r.get("id") in IDS]
    if {r["id"] for r in rows} != IDS:
        raise RuntimeError("model manifest missing required probe entries")
    for row in rows:
        target = args.directory / row["file"]
        if valid(target, row["sha256"]):
            print(f"cached {row['id']}: {row['sha256']}", flush=True)
            continue
        urls = [f"https://github.com/jub0t/Concat/releases/download/models-v1/{row['file']}", row["upstream"]]
        failures = []
        for url in urls:
            for attempt in range(3):
                tmp = None
                try:
                    with tempfile.NamedTemporaryFile(dir=args.directory, prefix="probe-", suffix=".part", delete=False) as out:
                        tmp = Path(out.name)
                        request = urllib.request.Request(url, headers={"User-Agent": "Concat-model-probe/1.0"})
                        with urllib.request.urlopen(request, timeout=90) as stream:
                            while block := stream.read(1024 * 1024):
                                out.write(block)
                    if not valid(tmp, row["sha256"]):
                        raise ValueError("SHA-256 mismatch")
                    tmp.replace(target)
                    print(f"verified {row['id']}: {row['sha256']}", flush=True)
                    break
                except (OSError, ValueError, urllib.error.URLError) as exc:
                    failures.append(f"{url}: {type(exc).__name__}: {exc}")
                    if tmp is not None:
                        tmp.unlink(missing_ok=True)
                    if attempt < 2:
                        time.sleep(2 ** attempt)
            if valid(target, row["sha256"]):
                break
        else:
            raise RuntimeError(f"Could not fetch verified {row['id']}: {'; '.join(failures)}")


if __name__ == "__main__":
    main()
