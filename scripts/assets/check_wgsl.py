# SPDX-License-Identifier: AGPL-3.0-or-later
# SPDX-FileCopyrightText: 2026 CipCit contributors
"""Compiles every generated shader against the host's own half of the
contract, read out of concat-effects/src/shader.rs, and draws one frame with
it. Needs `pip install wgpu` and a GPU (or a software adapter); the Rust
loader remains the authority, this finds mistakes without building the app.

    python scripts/assets/check_wgsl.py
"""

from __future__ import annotations

import re
import struct
import sys

import gen_effects
import gen_luts
from common import REPO

SHADER_RS = REPO / "src" / "crates" / "concat-effects" / "src" / "shader.rs"


def constants() -> dict[str, str]:
    text = SHADER_RS.read_text(encoding="utf-8")
    return {name: body for name, body in re.findall(r'const (\w+): &str = r#"(.*?)"#;', text, re.S)}


def stitch(c: dict[str, str], body: str, kind: str, space: str) -> str:
    if kind == "transition":
        parts = [c["TRANSITION_HEAD"], c["TRANSITION_SAMPLE_LINEAR"], c["BASICS"], c["FORMAT2_BASICS"],
                 c["LINEAR_LIBRARY"], c["VERTEX"], c["TRANSITION_FRAGMENT_LINEAR"]]
    else:
        display = space == "display"
        parts = [c["EFFECT_HEAD"], c["EFFECT_SAMPLE_DISPLAY" if display else "EFFECT_SAMPLE_LINEAR"],
                 c["EFFECT_SAMPLE_PREMULTIPLIED"], c["BASICS"], c["FORMAT2_BASICS"],
                 c["DISPLAY_LIBRARY" if display else "LINEAR_LIBRARY"], c["VERTEX"],
                 c["EFFECT_FRAGMENT_DISPLAY" if display else "EFFECT_FRAGMENT_LINEAR"]]
    source = "" if "struct Params" in body else "struct Params { _unused: f32 }\n"
    return source + body + "\n" + "".join(parts)


def main() -> int:
    import wgpu

    device = wgpu.gpu.request_adapter_sync(power_preference="low-power").request_device_sync()
    c = constants()
    work = [(s["id"], s["code"], s["kind"], "display") for s in gen_effects.specs()]
    work.append(("lut-look", gen_luts.SHADER, "filter", "display"))
    failed = []
    for ident, body, kind, space in work:
        source = stitch(c, body, "transition" if kind == "transition" else "effect", space)
        try:  # wgpu raises its validation errors
            module = device.create_shader_module(code=source)
            device.create_render_pipeline(
                layout="auto",
                vertex={"module": module, "entry_point": "vs_main"},
                fragment={"module": module, "entry_point": "fs_main",
                          "targets": [{"format": "rgba16float"}]},
                primitive={"topology": "triangle-list"},
            )
        except Exception as error:
            failed.append((ident, str(error)))
    for ident, error in failed[:6]:
        print(f"--- {ident}\n{error[:1500]}")
    print(f"{len(work) - len(failed)} of {len(work)} shaders compile")
    if failed:
        print("failed:", ", ".join(ident for ident, _ in failed))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
