# SPDX-License-Identifier: AGPL-3.0-or-later
# SPDX-FileCopyrightText: 2026 CipCit contributors
"""Transitions and video effects as effect packages (format 2, WGSL only).
CC0-1.0.

The WGSL is written here; a family is one program and its variants are the
constants in it (a direction, a shape, a colour), so each card is a different
picture rather than the same one at another speed.
"""

from __future__ import annotations

from pathlib import Path

from common import AUTHOR, slug, toml_string, write_text

# ── transitions ─────────────────────────────────────────────────────────

TRANSITION = """fn transition(uv: vec2<f32>, progress: f32) -> vec4<f32> {{
    if (progress <= 0.0) {{
        return from_at(uv);
    }}
    if (progress >= 1.0) {{
        return to_at(uv);
    }}
    let p = smoothstep(0.0, 1.0, progress);
    let aspect = frame.size.x / frame.size.y;
    let q = (uv - vec2<f32>(0.5)) * vec2<f32>(aspect, 1.0);
{body}
}}
"""

NOISE = """fn p_rand(p: vec2<f32>) -> f32 {
    var q = fract(p * vec2<f32>(0.1031, 0.1030));
    q = q + dot(q, q.yx + vec2<f32>(33.33));
    return fract((q.x + q.y) * q.x);
}

fn p_noise(p: vec2<f32>) -> f32 {
    let i = floor(p);
    let f = fract(p);
    let u = f * f * (3.0 - 2.0 * f);
    let a = p_rand(i);
    let b = p_rand(i + vec2<f32>(1.0, 0.0));
    let c = p_rand(i + vec2<f32>(0.0, 1.0));
    let d = p_rand(i + vec2<f32>(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

"""


def reveal(mask: str, soft: str = "0.012") -> str:
    """`mask` is 0..1: where it is low the next shot arrives first."""
    return (f"    let m = {mask};\n"
            f"    let edge = p * (1.0 + 2.0 * {soft}) - {soft};\n"
            f"    let k = 1.0 - smoothstep(edge - {soft}, edge + {soft}, m);\n"
            "    return mix(from_at(uv), to_at(uv), k);")


def transitions() -> list[dict]:
    out = []

    def add(category, name, body, xfade="fade", noise=False):
        code = (NOISE if noise else "") + TRANSITION.format(body=body)
        out.append({"name": name, "category": category, "code": code, "xfade": xfade})

    # Wipes along a line.
    for name, mask, xfade in (
        ("Wipe Left", "1.0 - uv.x", "wipeleft"), ("Wipe Right", "uv.x", "wiperight"),
        ("Wipe Up", "1.0 - uv.y", "wipeup"), ("Wipe Down", "uv.y", "wipedown"),
        ("Wipe Corner Top Left", "(uv.x + uv.y) * 0.5", "diagtl"),
        ("Wipe Corner Top Right", "(1.0 - uv.x + uv.y) * 0.5", "diagtr"),
        ("Wipe Corner Bottom Left", "(uv.x + 1.0 - uv.y) * 0.5", "diagbl"),
        ("Wipe Corner Bottom Right", "(2.0 - uv.x - uv.y) * 0.5", "diagbr"),
    ):
        add("Wipe", name, reveal(mask), xfade)
    add("Wipe", "Soft Wipe", reveal("uv.x", "0.22"), "smoothright")
    add("Wipe", "Soft Curtain", reveal("uv.y", "0.22"), "smoothdown")

    # Stripes, doors, tiles.
    for name, mask, xfade in (
        ("Blinds Across", "fract(uv.y * 9.0)", "hlslice"), ("Blinds Down", "fract(uv.x * 14.0)", "vuslice"),
        ("Fine Slats", "fract(uv.y * 32.0)", "hrslice"), ("Wide Shutters", "fract(uv.x * 4.0)", "vdslice"),
        ("Barn Doors Open", "abs(uv.x - 0.5) * 2.0", "vertopen"),
        ("Barn Doors Close", "1.0 - abs(uv.x - 0.5) * 2.0", "vertclose"),
        ("Lift Doors Open", "abs(uv.y - 0.5) * 2.0", "horzopen"),
        ("Lift Doors Close", "1.0 - abs(uv.y - 0.5) * 2.0", "horzclose"),
        ("Comb", "select(uv.x, 1.0 - uv.x, fract(uv.y * 6.0) > 0.5)", "wiperight"),
        ("Stairs", "(floor(uv.x * 8.0) / 8.0 + uv.y * 0.5) / 1.4", "wipedown"),
    ):
        add("Wipe", name, reveal(mask), xfade)

    # Shapes opening from the middle.
    for name, mask in (
        ("Circle Open", "length(q) / length(vec2<f32>(aspect, 1.0) * 0.5)"),
        ("Circle Close", "1.0 - length(q) / length(vec2<f32>(aspect, 1.0) * 0.5)"),
        ("Diamond Open", "(abs(q.x) + abs(q.y)) / (aspect * 0.5 + 0.5)"),
        ("Square Open", "max(abs(q.x) / (aspect * 0.5), abs(q.y) / 0.5)"),
        ("Cross Open", "min(abs(q.x) / (aspect * 0.5), abs(q.y) / 0.5)"),
        ("Star Open", "length(q) / (0.55 + 0.25 * cos(atan2(q.x, -q.y) * 5.0)) / (length(vec2<f32>(aspect, 1.0) * 0.5) / 0.3)"),
        ("Flower Open", "length(q) / (0.75 + 0.2 * cos(atan2(q.x, -q.y) * 8.0)) / (length(vec2<f32>(aspect, 1.0) * 0.5) / 0.55)"),
        ("Hexagon Open", "max(abs(q.x) * 0.866 + abs(q.y) * 0.5, abs(q.y)) / (aspect * 0.433 + 0.25)"),
        ("Heart Open", "length(vec2<f32>(q.x, -q.y - 0.55 * sqrt(abs(q.x)) + 0.25)) / (aspect * 0.75)"),
        ("Ripple Rings", "fract(length(q) * 6.0)"),
    ):
        add("Wipe", name, reveal(f"clamp({mask}, 0.0, 1.0)"), "circleopen")

    turn = "fract(atan2(q.x, -q.y) / 6.28318530718 + 1.0)"
    add("Wipe", "Clock Backwards", reveal(f"1.0 - {turn}"), "radial")
    add("Wipe", "Twin Hands", reveal(f"fract({turn} * 2.0)"), "radial")
    add("Wipe", "Pinwheel", reveal(f"fract({turn} * 6.0)"), "radial")
    add("Wipe", "Spiral Wipe", reveal(f"fract({turn} + length(q) * 3.0)"), "radial")

    # Movement: push (both move), cover (the next slides over), uncover.
    for way, vector in (("Left", "vec2<f32>(1.0, 0.0)"), ("Right", "vec2<f32>(-1.0, 0.0)"),
                        ("Up", "vec2<f32>(0.0, 1.0)"), ("Down", "vec2<f32>(0.0, -1.0)")):
        inside = "    let inside = all(a >= vec2<f32>(0.0)) && all(a <= vec2<f32>(1.0));\n"
        add("Slide", f"Push {way}",
            f"    let a = uv + {vector} * p;\n" + inside +
            f"    if (inside) {{\n        return from_at(a);\n    }}\n    return to_at(a - {vector});", f"slide{way.lower()}")
        add("Slide", f"Cover {way}",
            f"    let a = uv - {vector} * (1.0 - p);\n" + inside +
            "    if (inside) {\n        return to_at(a);\n    }\n"
            "    let under = from_at(uv);\n    return vec4<f32>(under.rgb * (1.0 - 0.45 * p), under.a);", f"cover{way.lower()}")
        add("Slide", f"Uncover {way}",
            f"    let a = uv + {vector} * p;\n" + inside +
            "    if (inside) {\n        return from_at(a);\n    }\n"
            "    let under = to_at(uv);\n    return vec4<f32>(under.rgb * (0.55 + 0.45 * p), under.a);", f"reveal{way.lower()}")
    for name, axis, count in (("Split Slide Rows", "uv.y", 6), ("Split Slide Columns", "uv.x", 6),
                              ("Shutter Slide", "uv.y", 14)):
        other = "x" if axis == "uv.y" else "y"
        add("Slide", name,
            f"    let way = select(-1.0, 1.0, fract(floor({axis} * {count}.0) * 0.5) < 0.25);\n"
            f"    var a = uv;\n    a.{other} = a.{other} + way * p;\n"
            f"    if (a.{other} >= 0.0 && a.{other} <= 1.0) {{\n        return from_at(a);\n    }}\n"
            f"    a.{other} = a.{other} - way;\n    return to_at(a);", "slideleft")

    # Zoom and spin.
    add("Zoom", "Zoom Through",
        "    let a = vec2<f32>(0.5) + (uv - vec2<f32>(0.5)) / (1.0 + p * 2.5);\n"
        "    let b = vec2<f32>(0.5) + (uv - vec2<f32>(0.5)) / (0.4 + 0.6 * p);\n"
        "    let k = smoothstep(0.35, 0.65, p);\n"
        "    return mix(from_at(a), to_at(fract(b)), k);", "zoomin")
    add("Zoom", "Zoom Away",
        "    let a = vec2<f32>(0.5) + (uv - vec2<f32>(0.5)) * (1.0 + p);\n"
        "    let b = vec2<f32>(0.5) + (uv - vec2<f32>(0.5)) / (2.2 - 1.2 * p);\n"
        "    let inside = all(a >= vec2<f32>(0.0)) && all(a <= vec2<f32>(1.0));\n"
        "    var first = to_at(b);\n    if (inside) {\n        first = from_at(a);\n    }\n"
        "    return mix(first, to_at(b), smoothstep(0.3, 0.8, p));", "zoomin")
    add("Zoom", "Punch In",
        "    let kick = sin(progress * 3.14159265);\n"
        "    var sum = vec4<f32>(0.0);\n"
        "    for (var i = 0; i < 9; i++) {\n"
        "        let s = 1.0 - kick * 0.22 * f32(i) / 8.0;\n"
        "        let a = vec2<f32>(0.5) + (uv - vec2<f32>(0.5)) * s;\n"
        "        sum += mix(from_at(a), to_at(a), step(0.5, progress));\n"
        "    }\n    return sum / 9.0;", "zoomin")
    for name, sign, spins in (("Spin Clockwise", "1.0", "1.0"), ("Spin Back", "-1.0", "1.0"), ("Twister", "1.0", "2.0")):
        add("Spin", name,
            f"    let half_way = 1.0 - abs(p * 2.0 - 1.0);\n"
            f"    let angle = {sign} * {spins} * 6.28318530718 * p;\n"
            "    let c = cos(angle);\n    let s = sin(angle);\n"
            "    let r = vec2<f32>(q.x * c - q.y * s, q.x * s + q.y * c) * (1.0 + half_way * 1.5);\n"
            "    var a = r / vec2<f32>(aspect, 1.0) + vec2<f32>(0.5);\n"
            "    a = vec2<f32>(1.0) - abs(vec2<f32>(1.0) - fract(a * 0.5) * 2.0);\n"
            "    return mix(from_at(a), to_at(a), step(0.5, p));", "fade")

    # Dissolves.
    for name, scale, soft in (("Grain Dissolve", "frame.size.x / 3.0", "0.02"), ("Block Dissolve", "24.0", "0.005"),
                              ("Cloud Dissolve", "0.0", "0.12")):
        if scale == "0.0":
            mask = "p_noise(uv * vec2<f32>(aspect, 1.0) * 5.0) * 0.7 + p_noise(uv * vec2<f32>(aspect, 1.0) * 17.0) * 0.3"
        else:
            mask = f"p_rand(floor(uv * vec2<f32>(1.0, 1.0 / aspect) * {scale}))"
        add("Dissolve", name, reveal(mask, soft), "dissolve", noise=True)
    for name, way in (("Shadows First", "luma(from_at(uv).rgb)"), ("Highlights First", "1.0 - luma(from_at(uv).rgb)")):
        add("Dissolve", name, reveal(f"clamp({way}, 0.0, 1.0)", "0.18"), "fade")
    for name, colour, scale in (("Ember Burn", "vec3<f32>(2.4, 0.55, 0.05)", "6.0"),
                                ("Blue Flame", "vec3<f32>(0.1, 0.7, 2.6)", "9.0"),
                                ("Acid Melt", "vec3<f32>(0.4, 2.2, 0.15)", "4.0")):
        add("Dissolve", name,
            f"    let n = p_noise(uv * vec2<f32>(aspect, 1.0) * {scale}) * 0.75 + p_noise(uv * vec2<f32>(aspect, 1.0) * {scale} * 4.0) * 0.25;\n"
            "    let edge = p * 1.3 - 0.15;\n"
            "    let k = 1.0 - smoothstep(edge - 0.01, edge + 0.01, n);\n"
            "    let rim = 1.0 - smoothstep(0.0, 0.09, abs(n - edge));\n"
            "    let c = mix(from_at(uv), to_at(uv), k);\n"
            f"    return vec4<f32>(c.rgb + {colour} * rim, c.a);", "dissolve", noise=True)

    # Through a colour, and flashes of light.
    for name, colour, xfade in (
        ("Dip to Red", "vec3<f32>(0.6, 0.01, 0.02)", "fade"), ("Dip to Blue", "vec3<f32>(0.01, 0.05, 0.45)", "fade"),
        ("Dip to Cream", "vec3<f32>(0.85, 0.74, 0.55)", "fade"), ("Dip to Violet", "vec3<f32>(0.2, 0.02, 0.45)", "fade"),
    ):
        add("Basic", name,
            "    let side = mix(from_at(uv), to_at(uv), step(0.5, p));\n"
            f"    let k = 1.0 - abs(p * 2.0 - 1.0);\n    return vec4<f32>(mix(side.rgb, {colour}, k), side.a);", xfade)
    for name, colour in (("Warm Flash", "vec3<f32>(3.0, 1.6, 0.5)"), ("Cyan Flash", "vec3<f32>(0.4, 2.4, 3.0)"),
                         ("Magenta Flash", "vec3<f32>(3.0, 0.3, 2.2)")):
        add("Light", name,
            "    let side = mix(from_at(uv), to_at(uv), smoothstep(0.4, 0.6, p));\n"
            "    let k = pow(1.0 - abs(p * 2.0 - 1.0), 2.0);\n"
            f"    return vec4<f32>(side.rgb + {colour} * k, side.a);", "fadewhite")
    for name, colour, way in (("Light Sweep", "vec3<f32>(2.6, 2.2, 1.6)", "uv.x + uv.y * 0.35"),
                              ("Scanner Bar", "vec3<f32>(0.3, 2.4, 1.2)", "uv.y"),
                              ("Neon Sweep", "vec3<f32>(2.2, 0.2, 2.8)", "1.0 - uv.x + uv.y * 0.2")):
        add("Light", name,
            f"    let along = ({way}) / 1.4;\n"
            "    let at = p * 1.3 - 0.15;\n"
            "    let c = mix(from_at(uv), to_at(uv), 1.0 - smoothstep(at - 0.02, at + 0.02, along));\n"
            "    let glow = exp(-pow((along - at) * 18.0, 2.0));\n"
            f"    return vec4<f32>(c.rgb + {colour} * glow, c.a);", "wiperight")

    # Distortions.
    for name, warp in (
        ("Wave Melt", "vec2<f32>(sin(uv.y * 22.0 + p * 12.0), 0.0) * 0.09"),
        ("Water Drop", "normalize(q + vec2<f32>(0.0001)) * sin(length(q) * 40.0 - p * 30.0) * 0.045"),
        ("Heat Haze", "vec2<f32>(p_noise(uv * 14.0 + p * 6.0) - 0.5, p_noise(uv * 14.0 - p * 6.0) - 0.5) * 0.18"),
        ("Jelly", "vec2<f32>(sin(uv.y * 8.0 + p * 18.0), sin(uv.x * 8.0 + p * 18.0)) * 0.06"),
    ):
        add("Distort", name,
            "    let amount = sin(progress * 3.14159265);\n"
            f"    let a = clamp(uv + ({warp}) * amount, vec2<f32>(0.0), vec2<f32>(1.0));\n"
            "    return mix(from_at(a), to_at(a), smoothstep(0.3, 0.7, p));", "distance",
            noise="p_noise" in warp)
    for name, cells in (("Tile Flip", "vec2<f32>(8.0, 5.0)"), ("Column Flip", "vec2<f32>(10.0, 1.0)"),
                        ("Row Flip", "vec2<f32>(1.0, 8.0)")):
        add("Distort", name,
            f"    let cells = {cells};\n    let id = floor(uv * cells);\n"
            "    let start = (id.x + id.y) / (cells.x + cells.y) * 0.5;\n"
            "    let t = clamp((p - start) * 2.0, 0.0, 1.0);\n"
            "    let narrow = abs(cos(t * 3.14159265));\n"
            "    var local = fract(uv * cells) - vec2<f32>(0.5);\n"
            f"    if ({'cells.y' if 'Row' in name else 'cells.x'} > 1.0) {{\n"
            f"        local.{'y' if 'Row' in name else 'x'} = local.{'y' if 'Row' in name else 'x'} / max(narrow, 0.02);\n    }}\n"
            f"    if (abs(local.{'y' if 'Row' in name else 'x'}) > 0.5) {{\n        return vec4<f32>(0.0, 0.0, 0.0, 1.0);\n    }}\n"
            "    let a = (id + local + vec2<f32>(0.5)) / cells;\n"
            "    var c = from_at(a);\n    if (t > 0.5) {\n        c = to_at(a);\n    }\n"
            "    return vec4<f32>(c.rgb * (0.35 + 0.65 * narrow), c.a);", "squeezeh")
    add("Glitch", "Block Shift",
        "    let amount = sin(progress * 3.14159265);\n"
        "    let row = floor(uv.y * 18.0);\n    let tick = floor(progress * 14.0);\n"
        "    let shift = (p_rand(vec2<f32>(row, tick)) - 0.5) * amount * 0.5;\n"
        "    let a = vec2<f32>(fract(uv.x + shift), uv.y);\n"
        "    let pick = step(p_rand(vec2<f32>(row + 7.0, tick)), p);\n"
        "    return mix(from_at(a), to_at(a), pick);", "hlwind", noise=True)
    add("Glitch", "Colour Tear",
        "    let amount = sin(progress * 3.14159265) * 0.08;\n"
        "    let off = vec2<f32>(amount, amount * 0.3);\n"
        "    let r = mix(from_at(uv + off), to_at(uv + off), p).r;\n"
        "    let g = mix(from_at(uv), to_at(uv), p);\n"
        "    let b = mix(from_at(uv - off), to_at(uv - off), p).b;\n"
        "    return vec4<f32>(r, g.g, b, g.a);", "hblur")
    add("Glitch", "Static Cut",
        "    let amount = pow(sin(progress * 3.14159265), 2.0);\n"
        "    let tick = floor(progress * 30.0);\n"
        "    let snow = p_rand(floor(uv * frame.size / 3.0) + vec2<f32>(tick * 17.0, tick * 5.0));\n"
        "    let c = mix(from_at(uv), to_at(uv), step(0.5, progress));\n"
        "    return vec4<f32>(mix(c.rgb, vec3<f32>(snow * snow), amount), c.a);", "dissolve", noise=True)
    return out


# ── video effects ───────────────────────────────────────────────────────


def effects() -> list[dict]:
    out = []

    def add(category, name, body, params=(), noise=False, extra=""):
        """`body` is the inside of `effect`; `c` is the pixel under it."""
        struct = ""
        if params:
            struct = "struct Params {" + ",".join(f" {p[0]}: f32" for p in params) + " }\n\n"
        code = struct + (NOISE if noise else "") + extra + (
            "fn effect(uv: vec2<f32>) -> vec4<f32> {\n"
            "    let c = sample(uv);\n"
            "    let aspect = frame.size.x / frame.size.y;\n"
            "    let q = (uv - vec2<f32>(0.5)) * vec2<f32>(aspect, 1.0);\n"
            f"{body}\n}}\n")
        out.append({"name": name, "category": category, "code": code, "params": list(params)})

    speed = ("speed", "Speed", 0, 300, 100, "%")
    size = ("size", "Size", 25, 300, 100, "%")

    def rgb(r, g, b):
        return f"vec3<f32>({r / 255:.3f}, {g / 255:.3f}, {b / 255:.3f})"

    for name, dark, light in (
        ("Duotone Sunset", (60, 10, 90), (255, 170, 80)), ("Duotone Ocean", (5, 30, 80), (120, 240, 220)),
        ("Duotone Berry", (50, 0, 60), (255, 110, 170)), ("Duotone Forest", (8, 40, 24), (220, 245, 140)),
        ("Duotone Ink", (16, 18, 48), (240, 232, 214)), ("Duotone Pop", (220, 20, 90), (255, 236, 60)),
        ("Duotone Ice", (20, 40, 100), (235, 248, 255)), ("Duotone Rust", (40, 16, 8), (240, 140, 70)),
    ):
        add("Color", name,
            "    let y = clamp(luma(c.rgb), 0.0, 1.0);\n"
            f"    return vec4<f32>(mix({rgb(*dark)}, {rgb(*light)}, smoothstep(0.05, 0.95, y)), c.a);")
    for name, a, b, d in (("Tritone Film", (20, 20, 60), (190, 90, 90), (255, 235, 200)),
                          ("Tritone Neon", (30, 0, 70), (0, 190, 200), (255, 240, 120)),
                          ("Tritone Dusk", (10, 25, 45), (140, 80, 150), (255, 200, 170))):
        add("Color", name,
            "    let y = clamp(luma(c.rgb), 0.0, 1.0);\n"
            f"    let low = mix({rgb(*a)}, {rgb(*b)}, clamp(y * 2.0, 0.0, 1.0));\n"
            f"    return vec4<f32>(mix(low, {rgb(*d)}, clamp(y * 2.0 - 1.0, 0.0, 1.0)), c.a);")
    add("Color", "Negative", "    return vec4<f32>(vec3<f32>(1.0) - clamp(c.rgb, vec3<f32>(0.0), vec3<f32>(1.0)), c.a);")
    add("Color", "Solarize",
        "    let v = clamp(c.rgb, vec3<f32>(0.0), vec3<f32>(1.0));\n"
        "    return vec4<f32>(abs(v * 2.0 - vec3<f32>(1.0)), c.a);")
    add("Color", "Thermal Camera",
        "    let y = clamp(luma(c.rgb), 0.0, 1.0);\n"
        "    let heat = clamp(vec3<f32>(y * 3.0 - 1.0, 1.0 - abs(y * 2.6 - 1.5), 1.0 - abs(y * 3.2 - 0.8)), vec3<f32>(0.0), vec3<f32>(1.0));\n"
        "    return vec4<f32>(heat, c.a);")
    add("Color", "Night Vision",
        "    let y = clamp(luma(soften(uv, 1.0)) * 1.7, 0.0, 1.0);\n"
        "    var v = vec3<f32>(y * 0.18, y, y * 0.25) + grain_at(uv, 0.16);\n"
        "    v = v * (1.0 - smoothstep(0.35, 0.75, length(q * vec2<f32>(1.0 / aspect, 1.0))) * 0.85);\n"
        "    v = v * (0.9 + 0.1 * step(0.5, fract(uv.y * frame.size.y / 4.0)));\n"
        "    return vec4<f32>(v, c.a);")
    add("Color", "Hue Cycle",
        "    return vec4<f32>(hue_rotate(c.rgb, frame.clip_time * params.speed * 1.2), c.a);", [speed])
    add("Color", "Colour Splash Red",
        "    let keep = smoothstep(0.08, 0.25, c.r - max(c.g, c.b));\n"
        "    return vec4<f32>(mix(vec3<f32>(luma(c.rgb)), c.rgb, keep), c.a);")
    add("Color", "Colour Splash Blue",
        "    let keep = smoothstep(0.04, 0.2, c.b - max(c.r, c.g * 0.9));\n"
        "    return vec4<f32>(mix(vec3<f32>(luma(c.rgb)), c.rgb, keep), c.a);")

    # Mirrors and tiles.
    for name, expression in (
        ("Mirror Left", "vec2<f32>(0.5 - abs(uv.x - 0.5), uv.y)"),
        ("Mirror Right", "vec2<f32>(0.5 + abs(uv.x - 0.5), uv.y)"),
        ("Mirror Top", "vec2<f32>(uv.x, 0.5 - abs(uv.y - 0.5))"),
        ("Mirror Quad", "vec2<f32>(0.5) - abs(uv - vec2<f32>(0.5))"),
        ("Grid Two", "vec2<f32>(fract(uv.x * 2.0) * 0.5 + 0.25, uv.y)"),
        ("Grid Three Rows", "vec2<f32>(uv.x, fract(uv.y * 3.0) / 3.0 + 0.333)"),
        ("Grid Four", "fract(uv * 2.0)"), ("Grid Nine", "fract(uv * 3.0)"),
    ):
        add("Split", name, f"    return sample({expression});")
    for name, wedges in (("Kaleidoscope Six", 6), ("Kaleidoscope Eight", 8), ("Kaleidoscope Twelve", 12)):
        add("Split", name,
            f"    let wedge = 6.28318530718 / {wedges}.0;\n"
            "    var a = atan2(q.y, q.x) + frame.clip_time * params.speed * 0.002;\n"
            "    a = abs(fract(a / wedge) - 0.5) * wedge;\n"
            "    let p = vec2<f32>(cos(a), sin(a)) * length(q) / vec2<f32>(aspect, 1.0) + vec2<f32>(0.5);\n"
            "    return sample(vec2<f32>(1.0) - abs(vec2<f32>(1.0) - fract(p * 0.5) * 2.0));", [speed])

    # Movement and distortion.
    for name, x, y in (("Camera Shake", "0.012", "0.012"), ("Earthquake", "0.045", "0.03"),
                       ("Handheld Drift", "0.008", "0.006")):
        rate = "2.0" if "Drift" in name else "24.0"
        add("Motion", name,
            f"    let t = frame.clip_time * params.speed * 0.01 * {rate};\n"
            f"    let off = vec2<f32>((p_noise(vec2<f32>(t, 1.3)) - 0.5) * {x} * 2.0, (p_noise(vec2<f32>(7.1, t)) - 0.5) * {y} * 2.0);\n"
            f"    return sample((uv - vec2<f32>(0.5)) * (1.0 - {x} * 2.0) + vec2<f32>(0.5) + off);", [speed], noise=True)
    add("Motion", "Heartbeat Zoom",
        "    let t = fract(frame.clip_time * params.speed * 0.012);\n"
        "    let beat = exp(-t * 14.0) + 0.6 * exp(-abs(t - 0.22) * 18.0);\n"
        "    return sample((uv - vec2<f32>(0.5)) * (1.0 - beat * 0.09) + vec2<f32>(0.5));", [speed])
    add("Motion", "Slow Zoom In",
        "    let z = 1.0 / (1.0 + min(frame.clip_time * params.speed * 0.0004, 0.6));\n"
        "    return sample((uv - vec2<f32>(0.5)) * z + vec2<f32>(0.5));", [speed])
    add("Motion", "Sway",
        "    let angle = sin(frame.clip_time * params.speed * 0.02) * 0.06;\n"
        "    let r = vec2<f32>(q.x * cos(angle) - q.y * sin(angle), q.x * sin(angle) + q.y * cos(angle)) * 0.9;\n"
        "    return sample(r / vec2<f32>(aspect, 1.0) + vec2<f32>(0.5));", [speed])
    for name, warp in (
        ("Wave Warp", "vec2<f32>(sin(uv.y * 18.0 + t * 4.0) * 0.018, 0.0)"),
        ("Flag Wave", "vec2<f32>(0.0, sin(uv.x * 10.0 - t * 5.0) * 0.03 * uv.x)"),
        ("Pond Ripple", "normalize(q + vec2<f32>(0.0001)) * sin(length(q) * 48.0 - t * 7.0) * 0.009"),
        ("Liquid", "vec2<f32>(p_noise(uv * 6.0 + vec2<f32>(t, 0.0)) - 0.5, p_noise(uv * 6.0 + vec2<f32>(0.0, t)) - 0.5) * 0.05"),
        ("Hot Air", "vec2<f32>(p_noise(vec2<f32>(uv.x * 26.0, uv.y * 40.0 + t * 9.0)) - 0.5, 0.0) * 0.032 * uv.y"),
    ):
        add("Distort", name,
            "    let t = frame.clip_time * params.speed * 0.01;\n"
            f"    return sample(uv + {warp});", [speed], noise="p_noise" in warp)
    add("Distort", "Glass Tiles",
        "    let cell = vec2<f32>(28.0, 28.0 / aspect) * 100.0 / params.size;\n"
        "    let local = fract(uv * cell) - vec2<f32>(0.5);\n"
        "    return sample(uv + local * local * local * 0.12);", [size])
    add("Distort", "Hexagon Mosaic",
        "    let s = 0.018 * params.size / 100.0;\n"
        "    let p = vec2<f32>(uv.x * aspect, uv.y) / s;\n"
        "    let step_size = vec2<f32>(1.0, 1.7320508);\n"
        "    let a = p - step_size * floor(p / step_size) - step_size * 0.5;\n"
        "    let shifted = p - step_size * 0.5;\n"
        "    let b = shifted - step_size * floor(shifted / step_size) - step_size * 0.5;\n"
        "    var centre = p - a;\n    if (dot(b, b) < dot(a, a)) {\n        centre = p - b;\n    }\n"
        "    return sample(vec2<f32>(centre.x / aspect, centre.y) * s);", [size])
    add("Distort", "Magnifier",
        "    let r = length(q) / (0.3 * params.size / 100.0);\n"
        "    if (r > 1.0) {\n        return c;\n    }\n"
        "    let inner = sample((uv - vec2<f32>(0.5)) * mix(0.55, 1.0, r * r) + vec2<f32>(0.5));\n"
        "    let rim = smoothstep(0.94, 0.98, r);\n"
        "    return vec4<f32>(mix(inner.rgb, vec3<f32>(0.9), rim), inner.a);", [size])
    add("Distort", "Tiny Planet",
        "    let r = length(q) * 100.0 / params.size;\n"
        "    let a = atan2(q.x, q.y) / 6.28318530718 + 0.5;\n"
        "    let u = 1.0 - abs(1.0 - fract(a) * 2.0);\n"
        "    return sample(vec2<f32>(u, clamp(1.0 - r * 1.4, 0.0, 1.0)));", [size])

    # Blur.
    add("Blur", "Radial Spin Blur",
        "    var sum = vec3<f32>(0.0);\n"
        "    for (var i = 0; i < 13; i++) {\n"
        "        let a = (f32(i) / 12.0 - 0.5) * 0.12;\n"
        "        let r = vec2<f32>(q.x * cos(a) - q.y * sin(a), q.x * sin(a) + q.y * cos(a));\n"
        "        sum += sample(r / vec2<f32>(aspect, 1.0) + vec2<f32>(0.5)).rgb;\n"
        "    }\n    return vec4<f32>(sum / 13.0, c.a);")
    add("Blur", "Rush Blur",
        "    var sum = vec3<f32>(0.0);\n"
        "    for (var i = 0; i < 13; i++) {\n"
        "        sum += sample(vec2<f32>(0.5) + (uv - vec2<f32>(0.5)) * (1.0 - f32(i) * 0.012)).rgb;\n"
        "    }\n    return vec4<f32>(sum / 13.0, c.a);")
    add("Blur", "Tilt Shift",
        "    let away = smoothstep(0.1, 0.42, abs(uv.y - 0.55));\n"
        "    var sum = vec3<f32>(0.0);\n"
        "    for (var y = -2; y <= 2; y++) {\n        for (var x = -2; x <= 2; x++) {\n"
        "            sum += sample(uv + vec2<f32>(f32(x), f32(y)) * texel() * away * 4.0).rgb;\n"
        "        }\n    }\n    return vec4<f32>(saturation(sum / 25.0, 1.2), c.a);")
    add("Blur", "Focus Spot",
        "    let away = smoothstep(0.18, 0.5, length(q));\n"
        "    return vec4<f32>(mix(c.rgb, soften(uv, 9.0), away), c.a);")
    add("Blur", "Soft Dream",
        "    let haze = soften(uv, 7.0);\n"
        "    return vec4<f32>(screen(c.rgb, haze * 0.55), c.a);")

    # Drawn and printed looks.
    add("Stylize", "Pencil Sketch",
        "    let ink = 1.0 - clamp(edge_at(uv) * 2.6, 0.0, 1.0);\n"
        "    let paper = 0.93 + grain_at(uv, 0.05).r;\n"
        "    let shade = mix(0.78, 1.0, smoothstep(0.1, 0.55, luma(c.rgb)));\n"
        "    return vec4<f32>(vec3<f32>(ink * paper * shade), c.a);")
    add("Stylize", "Chalkboard",
        "    let line = clamp(edge_at(uv) * 2.4, 0.0, 1.0);\n"
        "    let board = vec3<f32>(0.07, 0.18, 0.13) + grain_at(uv, 0.05);\n"
        "    return vec4<f32>(mix(board, vec3<f32>(0.93, 0.95, 0.9), line), c.a);")
    for name, colour in (("Neon Edges Pink", "vec3<f32>(1.0, 0.15, 0.75)"), ("Neon Edges Blue", "vec3<f32>(0.1, 0.75, 1.0)"),
                         ("Neon Edges Gold", "vec3<f32>(1.0, 0.75, 0.2)")):
        add("Stylize", name,
            "    let line = clamp(edge_at(uv) * 2.8, 0.0, 1.0);\n"
            f"    return vec4<f32>(screen(c.rgb * 0.22, {colour} * line), c.a);")
    add("Stylize", "Emboss",
        "    let off = texel() * 2.0;\n"
        "    let d = luma(sample(uv - off).rgb) - luma(sample(uv + off).rgb);\n"
        "    return vec4<f32>(vec3<f32>(clamp(0.5 + d * 2.5, 0.0, 1.0)), c.a);")
    add("Stylize", "Comic Ink",
        "    let flat_colour = floor(saturation(soften(uv, 1.5), 1.35) * 5.0 + vec3<f32>(0.5)) / 5.0;\n"
        "    let line = smoothstep(0.12, 0.3, edge_at(uv));\n"
        "    return vec4<f32>(flat_colour * (1.0 - line), c.a);")
    add("Stylize", "Newsprint Dots",
        "    let pitch = 7.0 * params.size / 100.0;\n"
        "    let px = uv * frame.size;\n"
        "    let turned = vec2<f32>(px.x * 0.707 - px.y * 0.707, px.x * 0.707 + px.y * 0.707);\n"
        "    let d = length(fract(turned / pitch) - vec2<f32>(0.5));\n"
        "    let r = sqrt(clamp(1.0 - luma(c.rgb), 0.0, 1.0)) * 0.68;\n"
        "    let ink = 1.0 - smoothstep(r - 0.08, r + 0.08, d);\n"
        "    return vec4<f32>(mix(vec3<f32>(0.95, 0.92, 0.84), vec3<f32>(0.1, 0.09, 0.1), ink), c.a);", [size])
    add("Stylize", "Dot Screen Colour",
        "    let pitch = 10.0 * params.size / 100.0;\n"
        "    let cell = (floor(uv * frame.size / pitch) + vec2<f32>(0.5)) * pitch;\n"
        "    let d = length(uv * frame.size - cell) / pitch;\n"
        "    let v = sample(cell / frame.size).rgb;\n"
        "    return vec4<f32>(v * 1.3 * (1.0 - smoothstep(0.4, 0.52, d)), c.a);", [size])
    add("Stylize", "Oil Paint",
        "    var best = c.rgb;\n    var score = 10.0;\n"
        "    for (var k = 0; k < 4; k++) {\n"
        "        let side = vec2<f32>(select(-1.0, 1.0, (k & 1) == 1), select(-1.0, 1.0, k >= 2));\n"
        "        var mean = vec3<f32>(0.0);\n        var square = 0.0;\n"
        "        for (var y = 0; y < 4; y++) {\n            for (var x = 0; x < 4; x++) {\n"
        "                let v = sample(uv + vec2<f32>(f32(x), f32(y)) * side * texel() * 1.5).rgb;\n"
        "                mean += v;\n                square += luma(v) * luma(v);\n            }\n        }\n"
        "        mean = mean / 16.0;\n        let spread = square / 16.0 - luma(mean) * luma(mean);\n"
        "        if (spread < score) {\n            score = spread;\n            best = mean;\n        }\n    }\n"
        "    return vec4<f32>(best, c.a);")

    # Screens and old machines.
    add("Retro", "CRT Monitor",
        "    let bent = q * (1.0 + dot(q, q) * 0.09) / vec2<f32>(aspect, 1.0) + vec2<f32>(0.5);\n"
        "    if (any(bent < vec2<f32>(0.0)) || any(bent > vec2<f32>(1.0))) {\n        return vec4<f32>(0.0, 0.0, 0.0, c.a);\n    }\n"
        "    var v = sample(bent).rgb;\n"
        "    let column = i32(uv.x * frame.size.x) % 3;\n"
        "    var mask = vec3<f32>(0.72);\n    mask[column] = 1.25;\n"
        "    v = v * mask * (0.78 + 0.22 * sin(bent.y * frame.size.y * 2.0943951));\n"
        "    return vec4<f32>(vignette(v * 1.12, uv, 0.5), c.a);")
    add("Retro", "Old Television",
        "    let t = floor(frame.time * 24.0);\n"
        "    let roll = fract(uv.y + frame.time * 0.13);\n"
        "    var v = vec3<f32>(luma(sample(uv + vec2<f32>((p_rand(vec2<f32>(t, floor(uv.y * 90.0))) - 0.5) * 0.006, 0.0)).rgb));\n"
        "    v = v + grain_at(uv, 0.14) - vec3<f32>(0.09 * smoothstep(0.85, 1.0, roll));\n"
        "    return vec4<f32>(vignette(contrast(v, 1.15), uv, 0.75), c.a);", noise=True)
    add("Retro", "Silent Film",
        "    let t = floor(frame.time * 16.0);\n"
        "    let jump = vec2<f32>(0.0, (p_rand(vec2<f32>(t, 3.0)) - 0.5) * 0.008);\n"
        "    var v = vec3<f32>(luma(sample(uv + jump).rgb)) * vec3<f32>(1.08, 0.96, 0.76);\n"
        "    v = v * (0.88 + 0.2 * p_rand(vec2<f32>(t, 9.0)));\n"
        "    let scratch = p_rand(vec2<f32>(t, 17.0));\n"
        "    v = v + vec3<f32>(0.3) * (1.0 - smoothstep(0.0, 0.0016, abs(uv.x - scratch))) * step(0.4, p_rand(vec2<f32>(t, 23.0)));\n"
        "    let dust = p_noise(uv * vec2<f32>(aspect, 1.0) * 60.0 + vec2<f32>(t * 37.0, t * 11.0));\n"
        "    v = v * (1.0 - 0.7 * smoothstep(0.86, 0.92, dust));\n"
        "    return vec4<f32>(vignette(v, uv, 0.8), c.a);", noise=True)
    add("Retro", "Green Phosphor",
        "    let cell = floor(uv * frame.size / 3.0) * 3.0 / frame.size;\n"
        "    let y = floor(clamp(luma(sample(cell).rgb), 0.0, 1.0) * 5.0 + 0.5) / 5.0;\n"
        "    let scan = 0.7 + 0.3 * step(0.34, fract(uv.y * frame.size.y / 3.0));\n"
        "    return vec4<f32>(vec3<f32>(0.1, 1.0, 0.35) * y * scan, c.a);")
    for name, colours in (
        ("Handheld Green", ((15, 56, 15), (48, 98, 48), (139, 172, 15), (155, 188, 15))),
        ("Four Colour PC", ((0, 0, 0), (170, 0, 170), (0, 170, 170), (255, 255, 255))),
    ):
        picks = "".join(f"    if (y > {i * 0.25:.2f}) {{\n        v = {rgb(*col)};\n    }}\n" for i, col in enumerate(colours) if i)
        add("Retro", name,
            "    let pitch = 5.0;\n    let cell = (floor(uv * frame.size / pitch) + vec2<f32>(0.5)) * pitch / frame.size;\n"
            "    let checker = (floor(uv.x * frame.size.x / pitch) + floor(uv.y * frame.size.y / pitch)) % 2.0;\n"
            "    let y = luma(sample(cell).rgb) + (checker - 0.5) * 0.12;\n"
            f"    var v = {rgb(*colours[0])};\n" + picks + "    return vec4<f32>(v, c.a);")
    add("Retro", "Rewind",
        "    let band = p_noise(vec2<f32>(uv.y * 30.0, frame.time * 20.0));\n"
        "    let tear = smoothstep(0.62, 0.8, band) * 0.09;\n"
        "    let a = vec2<f32>(fract(uv.x + tear), uv.y);\n"
        "    var v = vec3<f32>(sample(a + vec2<f32>(0.008, 0.0)).r, sample(a).g, sample(a - vec2<f32>(0.008, 0.0)).b);\n"
        "    v = v + vec3<f32>(smoothstep(0.78, 0.9, band) * 0.6);\n"
        "    return vec4<f32>(saturation(v, 0.7), c.a);", noise=True)

    # Glitches.
    add("Glitch", "Block Corrupt",
        "    let tick = floor(frame.time * 9.0);\n"
        "    let block = floor(uv * vec2<f32>(10.0, 16.0));\n"
        "    let roll = p_rand(block + vec2<f32>(tick * 13.0, tick * 7.0));\n"
        "    if (roll < 0.9) {\n        return c;\n    }\n"
        "    let a = fract(uv + vec2<f32>(roll * 3.0, roll * 7.0));\n"
        "    let v = sample(a).rgb;\n    return vec4<f32>(v.gbr, c.a);", noise=True)
    add("Glitch", "Line Jitter",
        "    let tick = floor(frame.time * 20.0);\n"
        "    let row = floor(uv.y * frame.size.y / 4.0);\n"
        "    let shift = (p_rand(vec2<f32>(row, tick)) - 0.5) * 0.02 * step(0.7, p_rand(vec2<f32>(floor(row / 9.0), tick)));\n"
        "    return sample(vec2<f32>(uv.x + shift * 2.0, uv.y));", noise=True)
    add("Glitch", "Chroma Pulse",
        "    let beat = exp(-fract(frame.clip_time * params.speed * 0.02) * 7.0);\n"
        "    let off = q / vec2<f32>(aspect, 1.0) * beat * 0.07;\n"
        "    return vec4<f32>(sample(uv + off).r, c.g, sample(uv - off).b, c.a);", [speed])
    add("Glitch", "Double Vision",
        "    let off = vec2<f32>(sin(frame.clip_time * 3.1), cos(frame.clip_time * 2.3)) * 0.022;\n"
        "    return vec4<f32>(mix(c.rgb, sample(uv + off).rgb, 0.45), c.a);")
    add("Glitch", "Strobe",
        "    let on = step(fract(frame.clip_time * params.speed * 0.06), 0.18);\n"
        "    return vec4<f32>(c.rgb + vec3<f32>(on * 0.85), c.a);", [speed])

    # Light over the picture.
    for name, colour, x in (("Warm Leak", "vec3<f32>(1.0, 0.45, 0.1)", "0.0"), ("Rose Leak", "vec3<f32>(1.0, 0.2, 0.5)", "1.0"),
                            ("Cyan Leak", "vec3<f32>(0.1, 0.7, 1.0)", "0.0")):
        add("Light", name,
            "    let t = frame.clip_time * params.speed * 0.01;\n"
            f"    let from_side = abs(uv.x - {x});\n"
            "    let bloom = p_noise(uv * vec2<f32>(2.0, 3.0) + vec2<f32>(t * 0.6, t * 0.25));\n"
            "    let glow = smoothstep(0.85, 0.0, from_side + (bloom - 0.5) * 0.6);\n"
            f"    return vec4<f32>(screen(c.rgb, {colour} * glow * 0.85), c.a);", [speed], noise=True)
    add("Light", "Lens Flare",
        "    let t = frame.clip_time * params.speed * 0.002;\n"
        "    let sun = vec2<f32>((fract(t) - 0.5) * aspect, -0.28);\n"
        "    var light = vec3<f32>(1.0, 0.85, 0.55) * (0.03 / (length(q - sun) + 0.02)) * 0.6;\n"
        "    light += vec3<f32>(0.6, 0.75, 1.0) * exp(-abs(q.y - sun.y) * 120.0) * exp(-abs(q.x - sun.x) * 2.5);\n"
        "    for (var i = 1; i < 5; i++) {\n"
        "        let spot = sun * (1.0 - f32(i) * 0.48);\n"
        "        let r = 0.025 + 0.022 * f32(i % 3);\n"
        "        light += vec3<f32>(0.35, 0.5, 0.9) * (1.0 - smoothstep(r * 0.8, r, length(q - spot))) * 0.18;\n"
        "    }\n    return vec4<f32>(screen(c.rgb, clamp(light, vec3<f32>(0.0), vec3<f32>(1.0))), c.a);", [speed])
    add("Light", "God Rays",
        "    var rays = 0.0;\n"
        "    let origin = vec2<f32>(0.5, 0.12);\n"
        "    for (var i = 0; i < 24; i++) {\n"
        "        let a = mix(uv, origin, f32(i) / 30.0);\n"
        "        rays += max(luma(sample(a).rgb) - 0.62, 0.0);\n"
        "    }\n    return vec4<f32>(screen(c.rgb, vec3<f32>(1.0, 0.9, 0.7) * clamp(rays / 7.0, 0.0, 1.0)), c.a);")
    add("Light", "Highlight Bloom",
        "    var glow = vec3<f32>(0.0);\n"
        "    for (var i = 0; i < 24; i++) {\n"
        "        let a = f32(i) * 2.3999632;\n"
        "        let r = sqrt(f32(i) + 0.5) * 6.0;\n"
        "        glow += max(sample(uv + vec2<f32>(cos(a), sin(a)) * r * texel()).rgb - vec3<f32>(0.6), vec3<f32>(0.0));\n"
        "    }\n    return vec4<f32>(screen(c.rgb, clamp(glow / 9.0, vec3<f32>(0.0), vec3<f32>(1.0))), c.a);")
    add("Light", "Star Filter",
        "    var star = vec3<f32>(0.0);\n"
        "    for (var i = 1; i < 12; i++) {\n"
        "        let d = f32(i) * 5.0 * texel();\n"
        "        let w = 1.0 - f32(i) / 12.0;\n"
        "        for (var k = 0; k < 4; k++) {\n"
        "            let way = vec2<f32>(select(-1.0, 1.0, (k & 1) == 1), select(-1.0, 1.0, k >= 2));\n"
        "            star += max(sample(uv + d * way).rgb - vec3<f32>(0.78), vec3<f32>(0.0)) * w;\n"
        "        }\n    }\n    return vec4<f32>(screen(c.rgb, clamp(star * 0.7, vec3<f32>(0.0), vec3<f32>(1.0))), c.a);")

    # Things drifting over the picture. One grid cell, one thing.
    def particles(name, grid, fall, sway, shape, colour, amount="0.55"):
        add("Atmosphere", name,
            "    var v = c.rgb;\n"
            "    let t = frame.clip_time * params.speed * 0.01;\n"
            "    for (var layer = 0; layer < 3; layer++) {\n"
            "        let depth = 1.0 + f32(layer) * 0.55;\n"
            f"        var p = q * {grid} * depth * 100.0 / params.size;\n"
            f"        p.y = p.y - t * {fall} / depth;\n"
            "        let cell = floor(p);\n"
            "        let seed = p_rand(cell + vec2<f32>(f32(layer) * 19.0, 3.0));\n"
            f"        if (seed > {amount}) {{\n            continue;\n        }}\n"
            "        var d = fract(p) - vec2<f32>(0.5);\n"
            f"        d.x = d.x + sin(t * 1.7 + seed * 40.0) * {sway} + (p_rand(cell.yx) - 0.5) * 0.4;\n"
            "        d.y = d.y + (p_rand(cell + vec2<f32>(5.0, 11.0)) - 0.5) * 0.4;\n"
            f"{shape}\n"
            f"        v = mix(v, {colour}, clamp(k, 0.0, 1.0) / depth);\n"
            "    }\n    return vec4<f32>(v, c.a);", [speed, size], noise=True)

    dot = "        let k = 1.0 - smoothstep(0.05, 0.11 + seed * 0.08, length(d));"
    particles("Snowfall", "9.0", "1.6", "0.2", dot, "vec3<f32>(1.0)")
    particles("Blizzard", "14.0", "7.0", "0.4", dot, "vec3<f32>(0.95, 0.97, 1.0)", "0.8")
    particles("Embers", "9.0", "-1.4", "0.25", dot, "vec3<f32>(1.0, 0.45, 0.08)", "0.35")
    particles("Bubbles", "6.0", "-1.1", "0.18",
              "        let r = 0.12 + seed * 0.3;\n        let k = (1.0 - smoothstep(0.0, 0.035, abs(length(d) - r))) * 0.8 + (1.0 - smoothstep(0.0, 0.04, length(d + vec2<f32>(r * 0.4, r * 0.4))));",
              "vec3<f32>(0.85, 0.95, 1.0)", "0.4")
    particles("Confetti", "8.0", "3.0", "0.3",
              "        let a = t * 5.0 + seed * 40.0;\n        let r = vec2<f32>(d.x * cos(a) - d.y * sin(a), d.x * sin(a) + d.y * cos(a));\n        let k = select(0.0, 1.0, abs(r.x) < 0.16 && abs(r.y) < 0.075);",
              "vec3<f32>(fract(seed * 7.0), fract(seed * 13.0 + 0.3), fract(seed * 29.0 + 0.6))")
    particles("Sparkle Overlay", "6.0", "0.0", "0.0",
              "        let blink = pow(max(sin(t * 4.0 + seed * 90.0), 0.0), 6.0);\n        let k = blink * (0.012 / (abs(d.x * d.y) + 0.012) - 0.25) * (1.0 - smoothstep(0.2, 0.46, length(d)));",
              "vec3<f32>(1.0, 0.97, 0.85)", "0.3")
    particles("Fireflies", "5.0", "-0.15", "0.35",
              "        let pulse = 0.5 + 0.5 * sin(t * 3.0 + seed * 80.0);\n        let k = pulse * (0.036 / (length(d) + 0.014) - 0.11);",
              "vec3<f32>(0.85, 1.0, 0.35)", "0.3")
    particles("Bokeh", "3.5", "-0.12", "0.1",
              "        let r = 0.18 + seed * 0.4;\n        let k = (1.0 - smoothstep(r * 0.82, r, length(d))) * 0.34;",
              "vec3<f32>(1.0, 0.82, 0.5)", "0.5")
    particles("Floating Hearts", "6.0", "-1.0", "0.2",
              "        let h = vec2<f32>(d.x, -d.y - 0.45 * sqrt(abs(d.x)) + 0.1);\n        let k = 1.0 - smoothstep(0.17, 0.19, length(h));",
              "vec3<f32>(1.0, 0.25, 0.45)", "0.28")
    particles("Falling Petals", "7.0", "1.2", "0.45",
              "        let a = t * 2.0 + seed * 30.0;\n        let r = vec2<f32>(d.x * cos(a) - d.y * sin(a), d.x * sin(a) + d.y * cos(a));\n        let k = 1.0 - smoothstep(0.85, 1.0, length(r / vec2<f32>(0.19, 0.1)));",
              "vec3<f32>(1.0, 0.66, 0.76)", "0.4")
    particles("Falling Leaves", "5.0", "1.3", "0.5",
              "        let a = sin(t * 2.0 + seed * 30.0);\n        let r = vec2<f32>(d.x * cos(a) - d.y * sin(a), d.x * sin(a) + d.y * cos(a));\n        let k = 1.0 - smoothstep(0.9, 1.0, abs(r.x) / 0.24 + abs(r.y) / 0.12);",
              "vec3<f32>(0.82, 0.38 + seed * 0.4, 0.05)", "0.35")
    add("Atmosphere", "Heavy Rain",
        "    var v = c.rgb * 0.88;\n"
        "    let t = frame.clip_time * params.speed * 0.01;\n"
        "    for (var layer = 0; layer < 3; layer++) {\n"
        "        let depth = 1.0 + f32(layer) * 0.6;\n"
        "        let column = floor((q.x + q.y * 0.18) * 70.0 * depth);\n"
        "        let seed = p_rand(vec2<f32>(column, f32(layer)));\n"
        "        let fall = fract(q.y * 1.4 * depth - t * (2.6 + seed) + seed * 9.0);\n"
        "        v = v + vec3<f32>(0.62, 0.7, 0.82) * (1.0 - smoothstep(0.0, 0.17, fall)) * step(seed, 0.45) * 0.45 / depth;\n"
        "    }\n    return vec4<f32>(v, c.a);", [speed], noise=True)
    add("Atmosphere", "Drifting Fog",
        "    let t = frame.clip_time * params.speed * 0.002;\n"
        "    let p = q * 2.2 + vec2<f32>(t, 0.0);\n"
        "    let fog = p_noise(p) * 0.6 + p_noise(p * 2.7 - vec2<f32>(t * 1.6, 0.0)) * 0.4;\n"
        "    let low = smoothstep(0.1, 1.0, uv.y);\n"
        "    return vec4<f32>(mix(c.rgb, vec3<f32>(0.82, 0.85, 0.88), clamp(fog * low * 1.1, 0.0, 0.85)), c.a);", [speed], noise=True)
    add("Atmosphere", "Speed Lines",
        "    let tick = floor(frame.time * 18.0);\n"
        "    let ray = floor((atan2(q.y, q.x) / 6.28318530718 + 0.5) * 160.0);\n"
        "    let seed = p_rand(vec2<f32>(ray, tick));\n"
        "    let reach = smoothstep(0.22 + seed * 0.35, 0.75, length(q));\n"
        "    return vec4<f32>(mix(c.rgb, vec3<f32>(1.0), step(0.72, seed) * reach), c.a);", noise=True)

    # Edges of the frame.
    for name, ratio in (("Cinema Bars", 2.39), ("Wide Bars", 2.0), ("Square Crop Bars", 1.0), ("Tall Bars", 0.5625),
                        ("Classic Bars", 1.3333)):
        add("Frame", name,
            "    let arrive = smoothstep(0.0, 0.5, frame.clip_time);\n"
            f"    let target_ratio = {ratio};\n"
            "    var out_colour = c.rgb;\n"
            "    let tall = max(1.0 - aspect / target_ratio, 0.0) * 0.5 * arrive;\n"
            "    let wide = max(1.0 - target_ratio / aspect, 0.0) * 0.5 * arrive;\n"
            "    if (uv.y < tall || uv.y > 1.0 - tall || uv.x < wide || uv.x > 1.0 - wide) {\n"
            "        out_colour = vec3<f32>(0.0);\n    }\n"
            "    return vec4<f32>(out_colour, c.a);")
    add("Frame", "Rounded Window",
        "    let r = 0.07;\n"
        "    let half_size = vec2<f32>(aspect, 1.0) * 0.5 - vec2<f32>(0.035);\n"
        "    let d = length(max(abs(q) - half_size + vec2<f32>(r), vec2<f32>(0.0))) - r;\n"
        "    let k = smoothstep(0.0, 0.003, d);\n"
        "    return vec4<f32>(mix(c.rgb, vec3<f32>(0.0), k), c.a);")
    add("Frame", "White Print Border",
        "    let side = 0.035;\n    let foot = 0.14;\n"
        "    if (uv.x < side / aspect || uv.x > 1.0 - side / aspect || uv.y < side || uv.y > 1.0 - foot) {\n"
        "        return vec4<f32>(0.96, 0.95, 0.91, 1.0);\n    }\n    return c;")
    add("Frame", "Blurred Surround",
        "    let inner = (uv - vec2<f32>(0.5)) / 0.78 + vec2<f32>(0.5);\n"
        "    if (all(inner >= vec2<f32>(0.0)) && all(inner <= vec2<f32>(1.0))) {\n        return sample(inner);\n    }\n"
        "    return vec4<f32>(soften(uv, 24.0) * 0.6, c.a);")
    add("Frame", "Viewfinder",
        "    var v = c.rgb;\n"
        "    let a = abs(uv - vec2<f32>(0.5));\n"
        "    let px = vec2<f32>(3.0) / frame.size;\n"
        "    let arm = vec2<f32>(0.07 / aspect, 0.07);\n"
        "    let on_x = abs(a.x - 0.43) < px.x && a.y > 0.43 - arm.y && a.y < 0.43 + px.y;\n"
        "    let on_y = abs(a.y - 0.43) < px.y && a.x > 0.43 - arm.x && a.x < 0.43 + px.x;\n"
        "    if (on_x || on_y || (length(q) < 0.014 && length(q) > 0.009)) {\n        v = vec3<f32>(1.0);\n    }\n"
        "    let lamp = length(q - vec2<f32>(-aspect * 0.5 + 0.11, -0.38));\n"
        "    if (lamp < 0.018 && fract(frame.clip_time) < 0.6) {\n        v = vec3<f32>(1.0, 0.1, 0.08);\n    }\n"
        "    return vec4<f32>(v, c.a);")
    for name, colour in (("Red Alert Edge", "vec3<f32>(0.85, 0.02, 0.02)"), ("Blue Night Edge", "vec3<f32>(0.02, 0.07, 0.4)"),
                         ("White Haze Edge", "vec3<f32>(0.97, 0.97, 0.95)")):
        add("Frame", name,
            "    let far = smoothstep(0.32, 0.72, length(q * vec2<f32>(1.0 / aspect, 1.0)));\n"
            f"    return vec4<f32>(mix(c.rgb, {colour}, far), c.a);")
    return out


# ── packages ────────────────────────────────────────────────────────────


def specs() -> list[dict]:
    out = []
    for kind, prefix, items in (("transition", "tr", transitions()), ("effect", "fx", effects())):
        for index, item in enumerate(items):
            out.append({**item, "kind": kind, "order": 200 + index,
                        "id": f"{AUTHOR}.{prefix}-{slug(item['name'])}"})
    return out


def manifest(spec: dict) -> str:
    lines = [
        "format = 2", "", "[effect]",
        f"id = {toml_string(spec['id'])}",
        f"name = {toml_string(spec['name'])}",
        f'kind = "{spec["kind"]}"',
        f"category = {toml_string(spec['category'])}",
        f"order = {spec['order']}",
        f"description = {toml_string(spec['name'] + ', CC0.')}",
    ]
    for key, label, low, high, default, unit in spec.get("params", []):
        lines += ["", "[[param]]", f"key = {toml_string(key)}", f"label = {toml_string(label)}",
                  f"min = {low}", f"max = {high}", f"default = {default}", "step = 1", f"unit = {toml_string(unit)}"]
    if spec["kind"] == "transition":
        lines += ["", "[transition]", 'entry = "effect.wgsl"', f'xfade = "{spec["xfade"]}"', 'fallback = "cross-fade"']
    else:
        lines += ["", "[wgsl]", 'entry = "effect.wgsl"', 'space = "display"']
    return "\n".join(lines) + "\n"


def build(out: Path) -> list[dict]:
    made = []
    for spec in specs():
        folder = out / spec["id"]
        write_text(folder / "effect.toml", manifest(spec))
        write_text(folder / "effect.wgsl", spec["code"])
        made.append({"id": spec["id"], "name": spec["name"], "category": spec["category"], "kind": spec["kind"]})
    return made
