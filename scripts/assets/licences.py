# SPDX-License-Identifier: AGPL-3.0-or-later
# SPDX-FileCopyrightText: 2026 CipCit contributors
"""Writes assets/cipcit-pack/LICENSES.md from fetch.json, so the record of
who made what follows what is actually fetched.

    python scripts/assets/licences.py
"""

from __future__ import annotations

import json
from pathlib import PurePosixPath

from common import COMMITTED, write_text


def document() -> str:
    manifest = json.loads((COMMITTED / "fetch.json").read_text(encoding="utf-8"))
    sources = {source["name"]: source for source in manifest["sources"]}
    fonts = [entry for entry in manifest["files"] if entry["kind"] == "font"]
    texts = {PurePosixPath(e["path"]).name.rsplit("-", 1)[0]: PurePosixPath(e["path"]).name
             for e in manifest["files"] if e["kind"] == "license" and e["path"].startswith("fonts/")}
    lines = [
        "# CipCit asset pack: licences",
        "",
        "Nothing here comes from CapCut or ByteDance. Each item is either made by",
        "the scripts in `scripts/assets/`, or fetched at build time from one of the",
        "sources below at a fixed commit and checked against the SHA-256 in",
        "`fetch.json`. This file is written by `scripts/assets/licences.py`.",
        "",
        "## Made for CipCit: CC0 1.0",
        "",
        "To the extent possible under law, the CipCit contributors have waived all",
        "copyright and related rights to the sound effects, music loops, colour",
        "look-up tables, transition and effect shaders, sticker drawings and text",
        "style presets that the scripts in `scripts/assets/` generate. The legal",
        "text is in `CC0-1.0.txt`. The generator scripts themselves are source",
        "code, under AGPL-3.0-or-later like the rest of CipCit.",
        "",
        "## Emoji",
        "",
        "### Twemoji: CC-BY 4.0",
        "",
        f"{sources['Twemoji']['attribution']}.",
        "Licence: https://creativecommons.org/licenses/by/4.0/ .",
        f"Source: {sources['Twemoji']['url']} at `{sources['Twemoji']['commit']}`.",
        "The files are unmodified. The pack carries the licence text as",
        "`licenses/twemoji-LICENSE-GRAPHICS.txt`. A published video or picture that",
        "shows a Twemoji graphic has to carry this credit.",
        "",
        "### Fluent Emoji: MIT",
        "",
        f"{sources['Fluent Emoji']['attribution']}.",
        f"Source: {sources['Fluent Emoji']['url']} at `{sources['Fluent Emoji']['commit']}`.",
        "The pack carries the licence text as `licenses/fluent-emoji-LICENSE.txt`.",
        "The files are unmodified.",
        "",
        "## Fonts",
        "",
        f"From {sources['Google Fonts']['url']} at `{sources['Google Fonts']['commit']}`,",
        "unmodified. Each family's full licence text is in `fonts/licenses/`.",
        "",
        "| Family | Licence | Licence file | Copyright |",
        "|---|---|---|---|",
    ]
    for entry in sorted(fonts, key=lambda e: e["family"]):
        stem = entry["family"].lower().replace(" ", "")
        credit = entry["attribution"].replace("|", "\\|")
        lines.append(f"| {entry['family']} | {entry['license']} | {texts.get(stem, '')} | {credit} |")
    return "\n".join(lines) + "\n"


if __name__ == "__main__":
    write_text(COMMITTED / "LICENSES.md", document())
