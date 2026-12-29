# SPDX-License-Identifier: AGPL-3.0-or-later
# SPDX-FileCopyrightText: 2026 CipCit contributors
"""Shared helpers for the asset-pack generators.

Everything a generator draws comes from an RNG seeded by the asset's own id,
so a pack built twice from the same sources is the same pack, and adding one
asset does not change any other.
"""

from __future__ import annotations

import hashlib
import json
import re
from pathlib import Path

import numpy as np

REPO = Path(__file__).resolve().parents[2]
COMMITTED = REPO / "assets" / "cipcit-pack"

#: The author every package and preset of the pack is under. Not the app's own
#: reserved author, which a package loaded from a folder may not use.
AUTHOR = "openpack"


def rng(*parts: object) -> np.random.Generator:
    digest = hashlib.sha256("/".join(map(str, parts)).encode()).digest()
    return np.random.default_rng(int.from_bytes(digest[:8], "little"))


def slug(text: str) -> str:
    return re.sub(r"[^a-z0-9]+", "-", text.lower()).strip("-")


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for block in iter(lambda: handle.read(1 << 16), b""):
            digest.update(block)
    return digest.hexdigest()


def write_text(path: Path, text: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    # Bytes, not text mode: the same file on Windows as on Linux.
    path.write_bytes(text.encode("utf-8"))


def write_json(path: Path, value: object) -> None:
    write_text(path, json.dumps(value, indent=1, ensure_ascii=False) + "\n")


def toml_string(text: str) -> str:
    """A TOML basic string. JSON's escapes are a subset TOML reads."""
    return json.dumps(text, ensure_ascii=False)
