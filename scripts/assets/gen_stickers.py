# SPDX-License-Identifier: AGPL-3.0-or-later
# SPDX-FileCopyrightText: 2026 CipCit contributors
"""Stickers drawn by this file, as die-cut SVG. CC0-1.0.

Every design is geometry written here; lettering uses the stroke alphabet
below rather than a font, so a sticker looks the same on every machine and
carries no font's licence with it. Each design comes in three colourways.
"""

from __future__ import annotations

import math
from pathlib import Path

from common import rng, slug, write_text

SIZE = 512
#: Room round the drawing for the die-cut edge.
PAD = 48
INK = "#1d1b2e"
WHITE = "#ffffff"

#: main, second, third, pale
PALETTES = {
    "sunny": ("#ffcf33", "#ff6b4a", "#34c6b0", "#fff3c4"),
    "candy": ("#ff5c9d", "#8f6bff", "#ffd166", "#ffe3ef"),
    "ocean": ("#2f9bff", "#1ec98b", "#ffb03a", "#dcefff"),
}

# ── shapes ──────────────────────────────────────────────────────────────
# A shape is (element without paint, fill, stroke, stroke width).


def path(d: str, fill: str = "none", stroke: str = INK, width: float = 10) -> tuple:
    return (f'path d="{d}"', fill, stroke, width)


def circle(cx, cy, r, fill="none", stroke=INK, width=10) -> tuple:
    return (f'circle cx="{cx:.1f}" cy="{cy:.1f}" r="{r:.1f}"', fill, stroke, width)


def ellipse(cx, cy, rx, ry, fill="none", stroke=INK, width=10, turn=0) -> tuple:
    extra = f' transform="rotate({turn} {cx} {cy})"' if turn else ""
    return (f'ellipse cx="{cx}" cy="{cy}" rx="{rx}" ry="{ry}"{extra}', fill, stroke, width)


def rect(x, y, w, h, r=0, fill="none", stroke=INK, width=10, turn=0) -> tuple:
    extra = f' transform="rotate({turn} {x + w / 2} {y + h / 2})"' if turn else ""
    return (f'rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{r}"{extra}', fill, stroke, width)


def line(points, stroke=INK, width=16, closed=False, fill="none") -> tuple:
    d = "M" + " L".join(f"{x:.1f} {y:.1f}" for x, y in points) + (" Z" if closed else "")
    return path(d, fill, stroke, width)


def polygon(points, fill, stroke=INK, width=10) -> tuple:
    return line(points, stroke, width, True, fill)


def star_points(cx, cy, points, outer, inner, turn=-90.0):
    out = []
    for i in range(points * 2):
        angle = math.radians(turn + i * 180.0 / points)
        radius = outer if i % 2 == 0 else inner
        out.append((cx + radius * math.cos(angle), cy + radius * math.sin(angle)))
    return out


def star(cx, cy, points, outer, inner, fill, turn=-90.0, width=10) -> tuple:
    return polygon(star_points(cx, cy, points, outer, inner, turn), fill, INK, width)


def sparkle(cx, cy, r, fill, width=8) -> tuple:
    k = r * 0.16
    return path(
        f"M{cx} {cy - r} Q{cx + k} {cy - k} {cx + r} {cy} Q{cx + k} {cy + k} {cx} {cy + r} "
        f"Q{cx - k} {cy + k} {cx - r} {cy} Q{cx - k} {cy - k} {cx} {cy - r} Z",
        fill, INK, width)


def heart(cx, cy, s, fill, width=10) -> tuple:
    return path(
        f"M{cx} {cy + s * 0.85} C{cx - s * 0.25} {cy + s * 0.6} {cx - s} {cy + s * 0.15} {cx - s} {cy - s * 0.32} "
        f"C{cx - s} {cy - s * 0.95} {cx - s * 0.2} {cy - s * 0.95} {cx} {cy - s * 0.4} "
        f"C{cx + s * 0.2} {cy - s * 0.95} {cx + s} {cy - s * 0.95} {cx + s} {cy - s * 0.32} "
        f"C{cx + s} {cy + s * 0.15} {cx + s * 0.25} {cy + s * 0.6} {cx} {cy + s * 0.85} Z",
        fill, INK, width)


def stroke_only(shape) -> bool:
    return shape[1] == "none"


def svg(shapes: list[tuple], halo: float = 34) -> str:
    """The die-cut: everything once in white and fat, then in colour."""
    body = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{-PAD} {-PAD} {SIZE + 2 * PAD} {SIZE + 2 * PAD}" width="{SIZE}" height="{SIZE}">']
    if halo:
        for element, fill, stroke, width in shapes:
            paint = "none" if fill == "none" else WHITE
            body.append(
                f'<{element} fill="{paint}" stroke="{WHITE}" stroke-width="{(width if stroke != "none" else 0) + halo}" '
                'stroke-linejoin="round" stroke-linecap="round"/>')
    for element, fill, stroke, width in shapes:
        body.append(
            f'<{element} fill="{fill}" stroke="{stroke}" stroke-width="{width if stroke != "none" else 0}" '
            'stroke-linejoin="round" stroke-linecap="round"/>')
    body.append("</svg>")
    return "\n".join(body) + "\n"


# ── lettering ───────────────────────────────────────────────────────────
# Strokes on a 4 wide, 6 tall grid.

GLYPHS = {
    "A": "0,6 0,2 2,0 4,2 4,6|0,4 4,4", "B": "0,0 3,0 4,1 4,2 3,3 0,3|3,3 4,4 4,5 3,6 0,6 0,0",
    "C": "4,1 3,0 1,0 0,1 0,5 1,6 3,6 4,5", "D": "0,0 2,0 4,2 4,4 2,6 0,6 0,0", "E": "4,0 0,0 0,6 4,6|0,3 3,3",
    "F": "4,0 0,0 0,6|0,3 3,3", "G": "4,1 3,0 1,0 0,1 0,5 1,6 3,6 4,5 4,3 2,3", "H": "0,0 0,6|4,0 4,6|0,3 4,3",
    "I": "1,0 3,0|2,0 2,6|1,6 3,6", "J": "4,0 4,5 3,6 1,6 0,5", "K": "0,0 0,6|4,0 0,4|1.5,2.5 4,6",
    "L": "0,0 0,6 4,6", "M": "0,6 0,0 2,3 4,0 4,6", "N": "0,6 0,0 4,6 4,0", "O": "1,0 3,0 4,1 4,5 3,6 1,6 0,5 0,1 1,0",
    "P": "0,6 0,0 3,0 4,1 4,2 3,3 0,3", "Q": "1,0 3,0 4,1 4,5 3,6 1,6 0,5 0,1 1,0|2.5,4.5 4,6",
    "R": "0,6 0,0 3,0 4,1 4,2 3,3 0,3|2,3 4,6", "S": "4,1 3,0 1,0 0,1 0,2 1,3 3,3 4,4 4,5 3,6 1,6 0,5",
    "T": "0,0 4,0|2,0 2,6", "U": "0,0 0,5 1,6 3,6 4,5 4,0", "V": "0,0 2,6 4,0", "W": "0,0 1,6 2,2 3,6 4,0",
    "X": "0,0 4,6|4,0 0,6", "Y": "0,0 2,3 4,0|2,3 2,6", "Z": "0,0 4,0 0,6 4,6",
    "0": "1,0 3,0 4,1 4,5 3,6 1,6 0,5 0,1 1,0", "1": "1,1 2,0 2,6|1,6 3,6", "2": "0,1 1,0 3,0 4,1 4,2 0,6 4,6",
    "3": "0,0 4,0 2,2.5 4,4 4,5 3,6 1,6 0,5", "4": "3,6 3,0 0,4 4,4", "5": "4,0 0,0 0,3 3,3 4,4 4,5 3,6 0,6",
    "6": "3,0 1,0 0,2 0,5 1,6 3,6 4,5 4,4 3,3 0,3", "7": "0,0 4,0 1.5,6", "8": "1,0 3,0 4,1 4,2 3,3 1,3 0,2 0,1 1,0|1,3 0,4 0,5 1,6 3,6 4,5 4,4 3,3",
    "9": "4,3 1,3 0,2 0,1 1,0 3,0 4,1 4,4 3,6 1,6", "!": "2,0 2,4|2,5.9 2,6", "?": "0,1 1,0 3,0 4,1 4,2 2,3.5 2,4|2,5.9 2,6",
    "#": "1.5,0 0.8,6|3.4,0 2.7,6|0,2 4,2|0,4 4,4", "&": "4,6 1,2 1,1 2,0 3,1 3,2 0,4 0,5 1,6 2,6 4,3.5", "%": "0,6 4,0|0,0.5 1,0 1,1.5 0,1.5 0,0.5|3,4.5 4,4.5 4,6 3,6 3,4.5",
    "+": "2,1 2,5|0,3 4,3", ".": "2,5.9 2,6", "-": "0.5,3 3.5,3", " ": "",
}


def word(text: str, cx: float, cy: float, width: float, height: float, colour: str,
         weight: float = 0.3, edge: str = INK) -> list[tuple]:
    """`text` in the stroke alphabet, fitted into a box centred on (cx, cy)."""
    cells = sum(3.0 if ch == " " else 5.6 for ch in text) - 1.6
    unit = min(width / max(cells, 1), height / 6.0)
    thick = unit * 6 * weight * 0.55
    x = cx - cells * unit / 2
    y = cy - 3 * unit
    d = []
    for ch in text:
        for stroke in GLYPHS.get(ch, "").split("|"):
            if not stroke:
                continue
            points = [tuple(map(float, p.split(","))) for p in stroke.split()]
            d.append("M" + " L".join(f"{x + px * unit:.1f} {y + py * unit:.1f}" for px, py in points))
        x += unit * (3.0 if ch == " " else 5.6)
    joined = " ".join(d)
    return [path(joined, "none", edge, thick + 14), path(joined, "none", colour, thick)]


# ── designs ─────────────────────────────────────────────────────────────


def faces():
    """Round-cornered faces of this set's own: squircle heads, big features."""
    def head(c):
        return path("M256 76 C398 76 436 114 436 256 C436 398 398 436 256 436 C114 436 76 398 76 256 C76 114 114 76 256 76 Z", c[0], INK, 14)

    def cheeks(c):
        return [ellipse(140, 300, 30, 18, c[1], "none", 0), ellipse(372, 300, 30, 18, c[1], "none", 0)]

    def dots(y=220, r=24):
        return [circle(180, y, r, INK, "none", 0), circle(332, y, r, INK, "none", 0),
                circle(188, y - 8, r * 0.3, WHITE, "none", 0), circle(340, y - 8, r * 0.3, WHITE, "none", 0)]

    def arc_eyes(up=True, y=222):
        bend = -34 if up else 34
        return [path(f"M148 {y} Q180 {y + bend} 212 {y}", width=18), path(f"M300 {y} Q332 {y + bend} 364 {y}", width=18)]

    smile = path("M186 318 Q256 384 326 318", width=18)
    grin = path("M164 300 Q256 420 348 300 Z", INK, INK, 14)
    tongue = path("M214 362 Q256 330 298 362 Q256 396 214 362 Z", "#ff7a8a", "none", 0)
    flat = path("M194 336 L318 336", width=18)
    frown = path("M190 356 Q256 298 322 356", width=18)
    o_mouth = ellipse(256, 348, 36, 46, INK, INK, 10)

    def tear(x, y, c):
        return path(f"M{x} {y} C{x + 34} {y + 46} {x + 26} {y + 74} {x} {y + 74} C{x - 26} {y + 74} {x - 34} {y + 46} {x} {y} Z", "#64c8ff", INK, 8)

    designs = {
        "Happy": lambda c: [head(c), *cheeks(c), *dots(), smile],
        "Beaming": lambda c: [head(c), *cheeks(c), *arc_eyes(), grin, tongue],
        "Laughing": lambda c: [head(c), path("M146 196 L206 222 L146 248", width=18), path("M366 196 L306 222 L366 248", width=18), grin, tongue, tear(104, 246, c), tear(408, 246, c)],
        "Wink": lambda c: [head(c), *cheeks(c), circle(180, 220, 24, INK, "none", 0), path("M300 222 Q332 190 364 222", width=18), smile],
        "Cool Shades": lambda c: [head(c), rect(120, 184, 116, 72, 30, INK, INK, 10), rect(276, 184, 116, 72, 30, INK, INK, 10), path("M236 206 L276 206", width=14), path("M140 202 L168 202", "none", WHITE, 10), path("M296 202 L324 202", "none", WHITE, 10), path("M196 336 Q280 372 336 312", width=18)],
        "Love Eyes": lambda c: [head(c), heart(180, 222, 52, "#ff3b6b", 8), heart(332, 222, 52, "#ff3b6b", 8), grin, tongue],
        "Star Struck": lambda c: [head(c), star(180, 220, 5, 54, 24, "#fff06a", width=8), star(332, 220, 5, 54, 24, "#fff06a", width=8), grin],
        "Surprised": lambda c: [head(c), *dots(216, 28), path("M142 160 Q178 128 214 158", width=14), path("M298 158 Q334 128 370 160", width=14), o_mouth],
        "Thinking": lambda c: [head(c), *dots(224), path("M146 178 L216 160", width=14), path("M300 172 L368 180", width=14), path("M196 346 Q256 322 320 348", width=18), circle(146, 384, 30, c[1]), rect(152, 350, 40, 96, 20, c[1], INK, 10, -40)],
        "Sleepy": lambda c: [head(c), *arc_eyes(False, 218), ellipse(256, 350, 26, 22, INK), *word("ZZ", 396, 108, 110, 84, c[2])],
        "Crying": lambda c: [head(c), *arc_eyes(False, 224), tear(150, 244, c), tear(362, 244, c), frown],
        "Sad": lambda c: [head(c), *dots(236), path("M146 190 L210 170", width=14), path("M302 170 L366 190", width=14), frown],
        "Angry": lambda c: [head(c), path("M138 168 L222 204", width=20), path("M374 168 L290 204", width=20), *dots(240), frown],
        "Silly": lambda c: [head(c), circle(180, 216, 40, WHITE), circle(190, 222, 17, INK, "none", 0), circle(332, 222, 24, WHITE), circle(324, 216, 11, INK, "none", 0), path("M176 318 Q256 380 340 312", width=18), path("M268 350 C268 420 334 420 326 340 Z", "#ff7a8a", INK, 10)],
        "Nervous": lambda c: [head(c), *dots(228, 20), path("M184 344 l24 -18 l24 18 l24 -18 l24 18 l24 -18 l24 18", width=14), tear(390, 130, c)],
        "Neutral": lambda c: [head(c), *dots(), flat],
        "Kiss": lambda c: [head(c), *cheeks(c), *arc_eyes(True, 224), path("M244 322 Q296 330 256 350 Q296 368 244 378", width=16), heart(392, 372, 44, "#ff3b6b", 8)],
        "Dizzy": lambda c: [head(c), path("M148 190 L212 254 M212 190 L148 254", width=18), path("M300 190 L364 254 M364 190 L300 254", width=18), o_mouth],
        "Party Face": lambda c: [head(c), *arc_eyes(), grin, polygon([(300, 110), (420, 24), (392, 164)], c[2]), circle(420, 24, 22, c[1])],
        "Money Eyes": lambda c: [head(c), circle(180, 220, 46, "#3ecf6e"), circle(332, 220, 46, "#3ecf6e"), *word("+", 180, 220, 52, 52, WHITE), *word("+", 332, 220, 52, 52, WHITE), grin],
        "Mind Blown": lambda c: [star(256, 112, 11, 112, 62, c[1]), path("M76 256 C76 188 100 170 150 164 L362 164 C412 170 436 188 436 256 C436 398 398 436 256 436 C114 436 76 398 76 256 Z", c[0], INK, 14), *dots(248), o_mouth],
        "Shy": lambda c: [head(c), ellipse(146, 290, 48, 30, c[1], "none", 0), ellipse(366, 290, 48, 30, c[1], "none", 0), *arc_eyes(True, 236), path("M222 344 Q256 368 290 344", width=14)],
    }
    return designs


def hearts():
    return {
        "Solid Heart": lambda c: [heart(256, 256, 190, c[1], 14), path("M128 196 Q132 140 190 140", "none", WHITE, 20)],
        "Outline Heart": lambda c: [path(heart(256, 256, 180, "none")[0][8:-1], "none", INK, 56), path(heart(256, 256, 180, "none")[0][8:-1], "none", c[1], 34)],
        "Double Heart": lambda c: [heart(206, 236, 140, c[1], 14), heart(340, 326, 108, c[0], 14)],
        "Broken Heart": lambda c: [heart(256, 256, 190, c[1], 14), line([(262, 140), (222, 214), (290, 258), (232, 318), (258, 410)], WHITE, 20)],
        "Arrow Heart": lambda c: [line([(70, 390), (444, 122)], INK, 30), line([(70, 390), (444, 122)], c[2], 14), heart(256, 256, 150, c[1], 14), polygon([(470, 104), (398, 112), (442, 172)], c[2]), polygon([(72, 344), (108, 362), (60, 396)], c[2]), polygon([(104, 420), (122, 382), (60, 396)], c[2])],
        "Winged Heart": lambda c: [path("M178 222 C96 120 30 150 56 206 C30 216 44 262 82 262 C58 290 90 326 186 296 Z", c[3]), path("M334 222 C416 120 482 150 456 206 C482 216 468 262 430 262 C454 290 422 326 326 296 Z", c[3]), heart(256, 262, 118, c[1], 14)],
        "Pixel Heart": lambda c: [rect(76 + 45 * x, 112 + 45 * y, 45, 45, 0, c[1] if (x, y) != (2, 1) else WHITE, INK, 6) for y, row in enumerate([".XX...XX", "XXXX.XXXX", "XXXXXXXX", ".XXXXXX.", "..XXXX..", "...XX..."]) for x, ch in enumerate(row[:8]) if ch == "X"],
        "Heart Balloon": lambda c: [path("M256 372 Q226 410 262 438 Q292 460 250 486", width=8), heart(256, 214, 164, c[1], 12), polygon([(256, 354), (232, 386), (282, 386)], c[1]), path("M146 168 Q152 122 200 122", "none", WHITE, 18)],
        "Heart Bubble": lambda c: [path("M80 110 H432 Q456 110 456 134 V330 Q456 354 432 354 H230 L140 438 L156 354 H80 Q56 354 56 330 V134 Q56 110 80 110 Z", c[3], INK, 14), heart(256, 228, 86, c[1])],
        "Love Burst": lambda c: [star(256, 256, 14, 230, 172, c[0]), heart(256, 262, 112, c[1])],
        "Heart Trio": lambda c: [heart(160, 320, 100, c[1]), heart(316, 200, 130, c[0]), heart(392, 390, 66, c[2])],
        "Bandaged Heart": lambda c: [heart(256, 256, 190, c[1], 14), rect(116, 232, 280, 84, 36, "#f4c99b", INK, 10, -28), *[circle(236 + dx, 274 + dy, 7, "#c98d5c", "none", 0) for dx, dy in ((0, -10), (30, -26), (12, 18), (42, 2))]],
    }


def stars():
    def several(c, spots):
        return [sparkle(x, y, r, c[i % 3]) for i, (x, y, r) in enumerate(spots)]

    return {
        "Gold Star": lambda c: [star(256, 272, 5, 216, 100, c[0], width=14), path("M212 168 L232 132", "none", WHITE, 18)],
        "Soft Star": lambda c: [star(256, 272, 5, 200, 130, c[0], width=26)],
        "Burst 8": lambda c: [star(256, 256, 8, 222, 120, c[1])],
        "Burst 12": lambda c: [star(256, 256, 12, 222, 156, c[0]), circle(256, 256, 96, c[3])],
        "Burst 24": lambda c: [star(256, 256, 24, 218, 184, c[2])],
        "Twinkle": lambda c: [sparkle(256, 256, 220, c[0], 12)],
        "Twinkle Trio": lambda c: several(c, [(196, 300, 150), (368, 150, 96), (392, 376, 62)]),
        "Sparkle Cluster": lambda c: several(c, [(120, 140, 70), (292, 110, 46), (254, 280, 118), (410, 250, 60), (132, 394, 52), (368, 414, 76)]),
        "Shooting Star": lambda c: [line([(60, 446), (250, 270)], c[1], 30), line([(62, 356), (196, 232)], c[2], 24), line([(156, 456), (290, 330)], c[0], 24), star(340, 180, 5, 130, 60, c[0])],
        "Star Stack": lambda c: [star(150, 350, 5, 92, 42, c[2]), star(270, 250, 5, 118, 54, c[1]), star(384, 130, 5, 92, 42, c[0])],
        "Asterisk Bloom": lambda c: [line([(256 + 190 * math.cos(a), 256 + 190 * math.sin(a)), (256 - 190 * math.cos(a), 256 - 190 * math.sin(a))], c[1], 54) for a in (0.0, math.pi / 3, 2 * math.pi / 3)] + [circle(256, 256, 56, c[0])],
        "Orbit Star": lambda c: [ellipse(256, 270, 226, 78, "none", c[2], 24, -18), star(256, 260, 5, 150, 70, c[0]), path("M72 330 Q180 380 420 236", "none", c[2], 24)],
        "Comet": lambda c: [path("M330 130 C200 170 90 300 60 450 C190 420 330 320 392 196 Z", c[2]), circle(362, 156, 88, c[0]), sparkle(362, 156, 46, WHITE, 0)],
        "Glint Ring": lambda c: [circle(256, 256, 150, "none", c[1], 30), sparkle(362, 150, 100, c[0]), sparkle(130, 368, 60, c[2])],
    }


def arrows():
    def shaft(d, colour):
        return [path(d, "none", INK, 46), path(d, "none", colour, 26)]

    def headed(d, tip, angle, colour, size=70):
        x, y = tip
        a = math.radians(angle)
        points = [(x + size * math.cos(a), y + size * math.sin(a)),
                  (x + size * 0.8 * math.cos(a + 2.3), y + size * 0.8 * math.sin(a + 2.3)),
                  (x + size * 0.8 * math.cos(a - 2.3), y + size * 0.8 * math.sin(a - 2.3))]
        return shaft(d, colour) + [polygon(points, colour)]

    def chunky(turn, colour):
        base = [(70, 200), (270, 200), (270, 112), (446, 256), (270, 400), (270, 312), (70, 312)]
        a = math.radians(turn)
        return [polygon([(256 + (x - 256) * math.cos(a) - (y - 256) * math.sin(a),
                          256 + (x - 256) * math.sin(a) + (y - 256) * math.cos(a)) for x, y in base], colour, INK, 16)]

    out = {
        "Arrow Right": lambda c: chunky(0, c[1]), "Arrow Down": lambda c: chunky(90, c[0]),
        "Arrow Left": lambda c: chunky(180, c[2]), "Arrow Up": lambda c: chunky(270, c[1]),
        "Arrow Up Right": lambda c: chunky(-45, c[0]), "Arrow Down Right": lambda c: chunky(45, c[2]),
        "Curve Over": lambda c: headed("M70 350 C130 120 330 100 410 290", (404, 278), 68, c[1]),
        "Curve Under": lambda c: headed("M70 162 C130 392 330 412 410 222", (404, 234), -68, c[2]),
        "Loop Arrow": lambda c: headed("M50 330 C220 390 330 250 270 190 C210 130 150 220 210 290 C270 360 360 330 420 270", (412, 278), -46, c[0]),
        "Wavy Arrow": lambda c: headed("M44 256 Q94 176 144 256 T244 256 T344 256 T406 256", (398, 256), 0, c[1], 66),
        "Swoosh Arrow": lambda c: headed("M80 420 Q110 160 388 120", (380, 121), -9, c[2], 84),
        "U Turn": lambda c: headed("M120 420 V210 C120 80 390 80 390 210 V340", (390, 340), 90, c[1]),
        "Zigzag Arrow": lambda c: headed("M60 400 L170 240 L250 330 L390 150", (384, 158), -52, c[0]),
        "Refresh": lambda c: headed("M404 256 A148 148 0 1 1 352 143", (352, 143), 40, c[2], 66),
        "Double Chevron": lambda c: shaft("M96 120 L236 256 L96 392", c[1]) + shaft("M262 120 L402 256 L262 392", c[0]),
        "Triple Down": lambda c: shaft("M140 90 L256 180 L372 90", c[0]) + shaft("M140 210 L256 300 L372 210", c[1]) + shaft("M140 330 L256 420 L372 330", c[2]),
        "Point Here": lambda c: [*headed("M256 60 V292", (256, 300), 90, c[1], 90), ellipse(256, 438, 130, 34, "none", c[2], 22)],
        "Swipe Up Tag": lambda c: headed("M256 300 V130", (256, 128), -90, c[1], 84) + [rect(90, 336, 332, 110, 55, c[0], INK, 14), *word("SWIPE", 256, 391, 270, 58, WHITE)],
        "Look Tag": lambda c: [rect(56, 92, 300, 130, 40, c[1], INK, 14), *word("LOOK", 206, 157, 236, 70, WHITE)] + headed("M150 270 Q170 420 356 410", (346, 411), -4, c[2], 70),
        "Dashed Arrow": lambda c: [line([(60 + i * 84, 420 - i * 62), (100 + i * 84, 390 - i * 62)], c[2], 30) for i in range(4)] + [polygon([(456, 126), (366, 138), (420, 212)], c[2])],
    }
    return out


def bubbles():
    shapes = {
        "Round Bubble": "M256 76 C378 76 456 144 456 236 C456 328 378 396 256 396 C230 396 206 393 184 387 L92 446 L112 356 C76 326 56 284 56 236 C56 144 134 76 256 76 Z",
        "Box Bubble": "M84 100 H428 Q460 100 460 132 V320 Q460 352 428 352 H228 L128 436 L144 352 H84 Q52 352 52 320 V132 Q52 100 84 100 Z",
        "Cloud Thought": "M140 350 C60 356 36 262 96 232 C50 162 140 92 200 122 C224 56 344 56 362 128 C444 108 500 204 428 246 C494 298 430 376 364 346 C330 402 232 402 206 356 C188 372 156 368 140 350 Z M110 392 a26 26 0 1 0 1 0 Z M70 442 a18 18 0 1 0 1 0 Z",
        "Shout Bubble": "M256 42 L300 118 L392 70 L378 162 L476 172 L406 236 L488 306 L388 310 L420 406 L322 364 L300 462 L238 376 L156 448 L152 352 L50 376 L112 292 L30 232 L122 208 L76 110 L180 134 Z",
        "Pill Bubble": "M160 130 H352 C420 130 468 180 468 246 C468 312 420 362 352 362 H248 L168 430 L176 362 H160 C92 362 44 312 44 246 C44 180 92 130 160 130 Z",
    }
    marks = {"Blank": "", "Dots": "...", "Bang": "!", "Ask": "?", "Hi": "HI"}
    out = {}
    for shape_name, d in shapes.items():
        for mark_name, mark in marks.items():
            def design(c, d=d, mark=mark):
                drawn = [path(d, c[3], INK, 16)]
                if mark == "...":
                    drawn += [circle(x, 236, 26, c[1]) for x in (166, 256, 346)]
                elif mark:
                    drawn += word(mark, 256, 232, 190, 140, c[1], 0.34)
                return drawn
            out[f"{shape_name} {mark_name}"] = design
    return out


WORDS = [
    "WOW", "OMG", "LOL", "NEW", "SALE", "YES", "NO", "HEY", "BYE", "COOL", "FREE", "HOT", "LIVE", "LIKE",
    "SHARE", "FOLLOW", "SAVE", "TOP", "TIPS", "VS", "POV", "BTS", "DIY", "GO", "OK", "NICE", "BOOM", "FUN",
    "LOVE", "YUM", "OOPS", "WAIT", "STOP", "WIN", "EPIC", "BEST", "NOW", "SOON", "PART 1", "PART 2",
    "THE END", "NEXT", "#1", "100%", "?!", "HAHA", "MOOD", "VIBES", "DEAL", "SHOP",
]


def words():
    out = {}
    frames = ("burst", "tag", "plain", "ribbon", "cloud")
    for index, text in enumerate(WORDS):
        frame = frames[index % len(frames)]

        def design(c, text=text, frame=frame):
            if frame == "burst":
                return [star(256, 256, 16, 236, 184, c[0]), *word(text, 256, 256, 290, 150, c[1], 0.34)]
            if frame == "tag":
                return [rect(36, 156, 440, 200, 56, c[1], INK, 16, -6), *word(text, 256, 256, 364, 116, WHITE, 0.32)]
            if frame == "ribbon":
                return [polygon([(24, 190), (104, 190), (104, 352), (24, 352), (58, 270)], c[2]),
                        polygon([(488, 190), (408, 190), (408, 352), (488, 352), (454, 270)], c[2]),
                        rect(70, 156, 372, 176, 14, c[0], INK, 14), *word(text, 256, 244, 320, 100, c[1], 0.34)]
            if frame == "cloud":
                return [path("M120 372 C40 372 30 270 92 250 C60 170 160 124 208 158 C232 90 352 98 360 172 C440 150 492 236 440 272 C492 330 440 392 374 372 Z", c[3], INK, 14),
                        *word(text, 260, 268, 300, 120, c[1], 0.34)]
            return word(text, 256, 256, 420, 210, c[0], 0.38)

        out[text] = design
    return out


def weather():
    def rays(c, cx, cy, r0, r1, n=8):
        return [line([(cx + r0 * math.cos(i * math.tau / n), cy + r0 * math.sin(i * math.tau / n)),
                      (cx + r1 * math.cos(i * math.tau / n), cy + r1 * math.sin(i * math.tau / n))], c[1], 24) for i in range(n)]

    def cloud(fill, dy=0):
        return path(f"M132 {350 + dy} C50 {350 + dy} 42 {244 + dy} 118 {232 + dy} C112 {140 + dy} 238 {114 + dy} 276 {180 + dy} C330 {140 + dy} 416 {180 + dy} 398 {244 + dy} C482 {240 + dy} 488 {350 + dy} 400 {350 + dy} Z", fill, INK, 14)

    def drops(colour, y):
        return [path(f"M{x} {y} L{x - 24} {y + 56}", "none", colour, 24) for x in (170, 262, 354)]

    return {
        "Sun": lambda c: [*rays(c, 256, 256, 150, 214, 10), circle(256, 256, 112, c[0])],
        "Smiling Sun": lambda c: [*rays(c, 256, 256, 168, 220, 12), circle(256, 256, 136, c[0]), circle(208, 236, 16, INK, "none", 0), circle(304, 236, 16, INK, "none", 0), path("M200 290 Q256 340 312 290", width=16)],
        "Cloud": lambda c: [cloud(c[3])],
        "Sun Cloud": lambda c: [*rays(c, 336, 176, 100, 148), circle(336, 176, 76, c[0]), cloud(c[3], 50)],
        "Rain": lambda c: [cloud(c[3], -40), *drops("#46a8ff", 346)],
        "Storm": lambda c: [cloud("#b9c2d6", -60), polygon([(270, 290), (200, 400), (252, 400), (222, 486), (336, 354), (276, 354), (314, 290)], c[0])],
        "Snow": lambda c: [cloud(c[3], -50), *[sparkle(x, y, 34, "#8fd0ff", 6) for x, y in ((168, 372), (256, 434), (346, 374))]],
        "Snowflake": lambda c: [part for i in range(6) for a in [i * math.pi / 3] for part in (line([(256, 256), (256 + 200 * math.cos(a), 256 + 200 * math.sin(a))], c[2], 22), line([(256 + 176 * math.cos(a - 0.3), 256 + 176 * math.sin(a - 0.3)), (256 + 118 * math.cos(a), 256 + 118 * math.sin(a)), (256 + 176 * math.cos(a + 0.3), 256 + 176 * math.sin(a + 0.3))], c[2], 18))],
        "Moon": lambda c: [path("M330 66 C200 90 150 200 186 298 C222 396 330 430 434 374 C390 456 266 490 166 428 C58 360 44 218 112 134 C168 66 256 46 330 66 Z", c[0], INK, 14), sparkle(380, 160, 52, c[3], 6), sparkle(430, 270, 28, c[3], 5)],
        "Rainbow": lambda c: [path(f"M{256 - r} 366 A{r} {r} 0 0 1 {256 + r} 366", "none", colour, 34) for r, colour in ((206, c[1]), (170, c[0]), (134, c[2]), (98, "#8f6bff"))] + [circle(60, 372, 40, WHITE), circle(112, 388, 46, WHITE), circle(400, 388, 46, WHITE), circle(452, 372, 40, WHITE)],
        "Lightning": lambda c: [polygon([(300, 36), (126, 288), (236, 288), (196, 476), (392, 204), (276, 204), (356, 36)], c[0], INK, 16)],
        "Flame": lambda c: [path("M256 44 C300 140 404 176 404 306 C404 406 338 468 256 468 C174 468 108 406 108 306 C108 236 150 210 166 160 C196 190 206 214 210 246 C250 196 268 130 256 44 Z", c[1], INK, 16), path("M256 262 C290 312 330 330 330 384 C330 430 296 450 256 450 C216 450 182 430 182 384 C182 340 226 320 256 262 Z", c[0], "none", 0)],
        "Water Drop": lambda c: [path("M256 48 C330 180 396 248 396 326 C396 406 334 466 256 466 C178 466 116 406 116 326 C116 248 182 180 256 48 Z", c[2], INK, 16), path("M172 330 Q172 386 224 410", "none", WHITE, 22)],
    }


def nature():
    def petals(c, count, rx, ry, dist, colour):
        return [ellipse(256, 256 - dist, rx, ry, colour, INK, 10, 360 * i // count) if False else
                (f'ellipse cx="256" cy="{256 - dist}" rx="{rx}" ry="{ry}" transform="rotate({360 * i / count:.1f} 256 256)"', colour, INK, 10)
                for i in range(count)]

    leaf = lambda x, y, turn, colour: (f'path d="M{x} {y} C{x + 40} {y - 70} {x + 130} {y - 70} {x + 170} {y} C{x + 130} {y + 70} {x + 40} {y + 70} {x} {y} Z" transform="rotate({turn} {x} {y})"', colour, INK, 10)
    return {
        "Daisy": lambda c: [*petals(c, 12, 34, 92, 130, WHITE), circle(256, 256, 70, c[0])],
        "Blossom": lambda c: [*petals(c, 5, 76, 98, 108, c[1]), circle(256, 256, 52, c[0])],
        "Sunflower": lambda c: [*petals(c, 16, 30, 86, 140, c[0]), circle(256, 256, 98, "#8a5530"), *[circle(256 + 46 * math.cos(i), 256 + 46 * math.sin(i), 9, "#5f3517", "none", 0) for i in range(7)]],
        "Tulip": lambda c: [path("M256 300 V470", "none", "#2faa5b", 26), leaf(256, 440, -140, "#3ecf6e"), leaf(256, 430, -40, "#3ecf6e"), path("M146 120 L204 186 L256 82 L308 186 L366 120 C390 240 340 320 256 320 C172 320 122 240 146 120 Z", c[1], INK, 14)],
        "Leaf": lambda c: [path("M80 432 C80 200 220 80 440 72 C440 292 320 432 80 432 Z", "#3ecf6e", INK, 16), path("M80 432 C180 320 260 240 370 150", width=14)],
        "Sprig": lambda c: [path("M250 470 Q270 280 250 70", "none", "#2faa5b", 20), *[leaf(256, y, turn, "#3ecf6e") for y, turn in ((380, -30), (380, -150), (270, -35), (270, -145), (160, -40), (160, -140))]],
        "Monstera": lambda c: [path("M256 470 C120 420 40 300 70 180 C90 100 180 60 256 110 C332 60 422 100 442 180 C472 300 392 420 256 470 Z", "#2faa5b", INK, 16), path("M256 460 V130 M256 210 L130 166 M256 210 L382 166 M256 300 L110 268 M256 300 L402 268 M256 382 L156 360 M256 382 L356 360", "none", c[3], 14)],
        "Cactus": lambda c: [rect(196, 90, 120, 330, 60, "#3ecf6e", INK, 14), path("M196 270 H150 Q112 270 112 232 V176", "none", INK, 76), path("M196 270 H150 Q112 270 112 232 V176", "none", "#3ecf6e", 50), path("M316 310 H368 Q404 310 404 272 V220", "none", INK, 76), path("M316 310 H368 Q404 310 404 272 V220", "none", "#3ecf6e", 50), polygon([(150, 396), (362, 396), (332, 484), (180, 484)], c[1])],
        "Mushroom": lambda c: [rect(196, 250, 120, 196, 48, c[3]), path("M56 282 C56 150 148 66 256 66 C364 66 456 150 456 282 Z", c[1], INK, 14), circle(176, 180, 36, WHITE), circle(300, 140, 28, WHITE), circle(358, 222, 34, WHITE)],
        "Tree": lambda c: [rect(226, 320, 60, 150, 14, "#9a6236"), circle(176, 260, 96, "#3ecf6e"), circle(336, 260, 96, "#3ecf6e"), circle(256, 164, 118, "#3ecf6e"), circle(222, 140, 16, c[1]), circle(322, 236, 16, c[1]), circle(180, 272, 16, c[1])],
        "Pine Tree": lambda c: [rect(230, 390, 52, 82, 8, "#9a6236"), polygon([(256, 36), (356, 180), (310, 180), (402, 296), (346, 296), (442, 410), (70, 410), (166, 296), (110, 296), (202, 180), (156, 180)], "#2faa5b", INK, 14)],
        "Mountain": lambda c: [polygon([(36, 420), (198, 132), (290, 290), (348, 210), (476, 420)], c[2], INK, 14), polygon([(198, 132), (150, 218), (186, 204), (208, 232), (232, 196), (252, 226)], WHITE), circle(392, 110, 48, c[0])],
        "Wave": lambda c: [path("M36 330 C90 150 250 90 350 150 C404 184 390 264 326 260 C340 220 300 196 268 220 C224 256 250 340 342 340 C404 340 440 320 476 290 V420 H36 Z", c[2], INK, 16), path("M80 380 Q130 350 180 380 T280 380 T380 380 T440 378", "none", WHITE, 18)],
        "Paw": lambda c: [ellipse(256, 340, 104, 88, c[1]), ellipse(122, 238, 46, 58, c[1], INK, 10, -24), ellipse(206, 140, 46, 62, c[1], INK, 10, -8), ellipse(308, 140, 46, 62, c[1], INK, 10, 8), ellipse(392, 238, 46, 58, c[1], INK, 10, 24)],
        "Butterfly": lambda c: [path("M250 250 C150 60 30 90 62 210 C76 262 140 266 190 262 C110 292 100 400 170 416 C222 428 248 340 250 290 Z", c[1], INK, 12), path("M262 250 C362 60 482 90 450 210 C436 262 372 266 322 262 C402 292 412 400 342 416 C290 428 264 340 262 290 Z", c[1], INK, 12), circle(140, 170, 26, c[0]), circle(372, 170, 26, c[0]), rect(240, 190, 32, 210, 16, INK), path("M248 196 Q220 100 180 90 M264 196 Q292 100 332 90", width=10)],
        "Bee": lambda c: [ellipse(200, 150, 62, 92, "#dcefff", INK, 10, -30), ellipse(318, 150, 62, 92, "#dcefff", INK, 10, 30), ellipse(256, 300, 150, 112, c[0]), path("M214 196 Q194 300 214 404 M300 196 Q320 300 300 404", "none", INK, 34), circle(372, 280, 14, INK, "none", 0), path("M106 300 L60 300", width=14)],
    }


def food():
    return {
        "Coffee": lambda c: [path("M206 130 q-28 -34 0 -68 M270 130 q-28 -34 0 -68 M334 130 q-28 -34 0 -68", "none", c[2], 18), path("M376 230 C462 220 460 336 362 342", "none", INK, 46), path("M376 230 C462 220 460 336 362 342", "none", c[1], 24), path("M112 180 H384 V330 C384 410 322 448 248 448 C174 448 112 410 112 330 Z", c[1], INK, 16), ellipse(248, 182, 134, 30, "#7a4a2b")],
        "Bubble Tea": lambda c: [path("M270 40 L250 170", "none", INK, 44), path("M270 40 L250 170", "none", c[2], 24), polygon([(132, 150), (380, 150), (346, 470), (166, 470)], "#f3d2ab", INK, 14), rect(112, 120, 288, 46, 20, c[1]), *[circle(x, y, 20, "#4a2c1d", "none", 0) for x, y in ((200, 428), (250, 436), (302, 426), (224, 388), (282, 390), (320, 376), (188, 372))]],
        "Ice Cream": lambda c: [polygon([(168, 260), (344, 260), (256, 482)], "#e8b56a", INK, 14), path("M200 300 L300 390 M312 300 L220 396", "none", "#b98240", 10), circle(256, 224, 108, c[1]), circle(256, 128, 80, c[2]), circle(272, 46, 24, "#e5304a")],
        "Popsicle": lambda c: [rect(232, 350, 48, 128, 22, "#e8b56a"), path("M136 190 C136 90 190 44 256 44 C322 44 376 90 376 190 V380 H136 Z", c[1], INK, 16), path("M136 250 Q196 290 256 250 T376 250", "none", c[0], 30), path("M184 130 Q188 100 220 92", "none", WHITE, 20)],
        "Donut": lambda c: [circle(256, 256, 196, "#d99a55", INK, 14), path("M256 92 C360 92 424 160 420 250 C416 300 380 286 370 322 C356 370 306 332 270 390 C236 440 210 360 164 372 C116 384 130 316 102 292 C70 262 92 92 256 92 Z", c[1], INK, 10), circle(256, 256, 62, WHITE, INK, 14), *[rect(x, y, 34, 12, 6, colour, "none", 0, turn) for x, y, turn, colour in ((160, 160, 30, c[0]), (250, 122, -40, c[2]), (330, 168, 70, WHITE), (148, 250, -20, c[2]), (350, 260, 15, c[0]), (290, 130, 10, WHITE))]],
        "Pizza": lambda c: [polygon([(68, 128), (444, 128), (256, 474)], "#ffd25c", INK, 14), path("M58 134 C130 56 382 56 454 134 L434 166 C360 108 152 108 78 166 Z", "#d99a55", INK, 12), *[circle(x, y, r, "#e5483a") for x, y, r in ((192, 204, 34), (310, 226, 38), (250, 320, 32))]],
        "Burger": lambda c: [path("M76 210 C76 116 160 76 256 76 C352 76 436 116 436 210 Z", "#e8a14c", INK, 14), path("M66 236 Q100 206 134 236 T202 236 T270 236 T338 236 T406 236 T446 232 V262 H66 Z", "#4fc466", INK, 10), rect(66, 262, 380, 62, 31, "#8a4a2b"), polygon([(116, 262), (260, 262), (210, 322)], c[0]), path("M76 338 H436 C436 420 390 436 340 436 H172 C122 436 76 420 76 338 Z", "#e8a14c", INK, 14), *[ellipse(x, y, 12, 7, c[3], "none", 0) for x, y in ((188, 130), (256, 112), (324, 134), (228, 160), (300, 172))]],
        "Watermelon": lambda c: [path("M40 196 H472 C472 340 376 440 256 440 C136 440 40 340 40 196 Z", "#2faa5b", INK, 16), path("M80 208 H432 C430 318 354 400 256 400 C158 400 82 318 80 208 Z", "#ff5468", "none", 0), *[ellipse(x, y, 10, 18, INK, "none", 0, t) for x, y, t in ((162, 256, 20), (256, 250, 0), (350, 256, -20), (206, 318, 12), (306, 318, -12))]],
        "Avocado": lambda c: [path("M256 50 C330 50 350 150 390 230 C440 330 380 470 256 470 C132 470 72 330 122 230 C162 150 182 50 256 50 Z", "#4c8c3a", INK, 16), path("M256 92 C306 92 322 176 356 250 C394 330 346 428 256 428 C166 428 118 330 156 250 C190 176 206 92 256 92 Z", "#d8ec8e", "none", 0), circle(256, 318, 76, "#9a6236")],
        "Cherry": lambda c: [path("M168 326 C190 210 260 130 340 84 M346 322 C330 220 320 150 340 84", "none", "#2faa5b", 20), path("M340 84 C390 44 450 56 470 94 C430 132 372 126 340 84 Z", "#3ecf6e", INK, 10), circle(158, 376, 82, "#e5304a", INK, 14), circle(350, 372, 82, "#e5304a", INK, 14), path("M118 352 q10 -30 40 -30", "none", WHITE, 16), path("M310 348 q10 -30 40 -30", "none", WHITE, 16)],
        "Lemon Slice": lambda c: [circle(256, 256, 206, "#ffdf3d", INK, 16), circle(256, 256, 166, c[3], "none", 0), *[path(f"M256 256 L{256 + 150 * math.cos(a - 0.34):.1f} {256 + 150 * math.sin(a - 0.34):.1f} A150 150 0 0 1 {256 + 150 * math.cos(a + 0.34):.1f} {256 + 150 * math.sin(a + 0.34):.1f} Z", "#ffe97a", "#f2c21b", 8) for a in [i * math.tau / 8 for i in range(8)]]],
        "Cupcake": lambda c: [polygon([(128, 300), (384, 300), (350, 464), (162, 464)], c[2]), path("M186 312 L204 452 M256 312 V452 M326 312 L308 452", width=10), path("M112 310 C70 260 130 210 172 224 C160 150 246 118 286 164 C340 136 396 180 368 228 C432 228 446 300 390 314 Z", c[1], INK, 14), circle(268, 112, 34, "#e5304a")],
        "Cake Slice": lambda c: [polygon([(70, 240), (360, 130), (446, 250)], c[1]), polygon([(70, 240), (446, 250), (446, 430), (70, 420)], c[3]), path("M74 300 L442 312 M74 362 L442 374", "none", c[1], 26), circle(352, 116, 34, "#e5304a")],
        "Egg": lambda c: [path("M250 70 C360 60 380 160 440 220 C500 290 420 340 400 390 C370 470 260 420 180 440 C90 460 40 390 70 310 C100 240 70 190 120 130 C160 82 200 74 250 70 Z", WHITE, INK, 16), circle(258, 258, 92, "#ffc531"), path("M212 236 q8 -30 40 -36", "none", WHITE, 18)],
    }


def party():
    def confetti(c, seed):
        r = rng("confetti", seed)
        out = []
        for i in range(34):
            x, y = r.uniform(60, 452), r.uniform(60, 452)
            colour = c[i % 3]
            kind = i % 3
            if kind == 0:
                out.append(rect(round(x), round(y), 34, 18, 4, colour, INK, 6, int(r.uniform(0, 180))))
            elif kind == 1:
                out.append(circle(x, y, 12, colour, INK, 6))
            else:
                out.append(path(f"M{x:.0f} {y:.0f} q18 -22 30 0 t30 0", "none", colour, 12))
        return out

    return {
        "Balloon": lambda c: [path("M256 340 Q222 396 262 430 Q298 460 246 492", width=8), ellipse(256, 184, 130, 152, c[1], INK, 14), polygon([(256, 334), (232, 366), (280, 366)], c[1]), path("M172 140 Q184 90 228 72", "none", WHITE, 20)],
        "Balloons": lambda c: [path("M170 260 L250 480 M330 250 L260 480 M256 180 L256 480", width=8), ellipse(166, 196, 86, 106, c[2], INK, 12, -14), ellipse(346, 190, 86, 106, c[0], INK, 12, 14), ellipse(256, 130, 92, 112, c[1], INK, 12)],
        "Gift": lambda c: [rect(92, 230, 328, 232, 16, c[1], INK, 14), rect(70, 166, 372, 80, 16, c[1], INK, 14), rect(226, 166, 60, 296, 0, c[0]), path("M256 166 C180 40 80 90 160 160 Z", c[0], INK, 12), path("M256 166 C332 40 432 90 352 160 Z", c[0], INK, 12)],
        "Party Hat": lambda c: [polygon([(256, 74), (398, 428), (114, 428)], c[1], INK, 14), path("M214 180 L318 232 M178 270 L352 356 M146 350 L250 402", "none", c[0], 30), circle(256, 66, 40, c[2])],
        "Crown": lambda c: [polygon([(62, 400), (50, 140), (158, 252), (256, 92), (354, 252), (462, 140), (450, 400)], c[0], INK, 16), rect(62, 396, 388, 58, 12, c[0], INK, 14), circle(256, 312, 34, c[1]), circle(146, 330, 22, c[2]), circle(366, 330, 22, c[2]), circle(50, 130, 22, c[0]), circle(256, 80, 22, c[0]), circle(462, 130, 22, c[0])],
        "Trophy": lambda c: [path("M148 110 H60 C60 220 110 252 172 254 M364 110 H452 C452 220 402 252 340 254", "none", INK, 44), path("M148 110 H60 C60 220 110 252 172 254 M364 110 H452 C452 220 402 252 340 254", "none", c[0], 22), path("M138 60 H374 V190 C374 270 322 320 256 320 C190 320 138 270 138 190 Z", c[0], INK, 16), rect(232, 318, 48, 80, 0, c[0]), rect(156, 394, 200, 70, 14, c[1], INK, 14), star(256, 170, 5, 62, 28, WHITE, width=8)],
        "Medal": lambda c: [polygon([(120, 30), (220, 30), (288, 210), (196, 240)], c[2]), polygon([(392, 30), (292, 30), (224, 210), (316, 240)], c[1]), circle(256, 326, 140, c[0], INK, 16), circle(256, 326, 100, "none", WHITE, 14), *word("1", 256, 326, 100, 130, WHITE, 0.3)],
        "Firework": lambda c: [line([(256 + 70 * math.cos(a), 256 + 70 * math.sin(a)), (256 + (200 if i % 2 == 0 else 156) * math.cos(a), 256 + (200 if i % 2 == 0 else 156) * math.sin(a))], c[i % 3], 24) for i in range(16) for a in [i * math.tau / 16]] + [sparkle(256, 256, 62, c[0])],
        "Confetti": lambda c: confetti(c, 1),
        "Popper": lambda c: [polygon([(60, 452), (170, 210), (302, 342)], c[1], INK, 14), path("M108 372 L142 408 M140 300 L214 374", "none", c[0], 24), path("M236 236 q40 -90 110 -130 M290 284 q70 -40 164 -20 M208 196 q-10 -60 20 -140", "none", c[2], 20), *[circle(x, y, 18, c[i % 3]) for i, (x, y) in enumerate(((330, 190), (410, 130), (300, 66), (440, 340), (398, 214), (180, 110)))]],
        "Disco Ball": lambda c: [path("M256 30 V100", width=12), circle(256, 282, 182, "#c9d4ea", INK, 16), *[ellipse(256, 282, rx, 182, "none", INK, 6) for rx in (60, 128)], path("M256 100 V464 M86 220 H426 M76 290 H436 M92 362 H420", width=6), sparkle(150, 190, 52, c[0], 6), sparkle(380, 350, 40, c[1], 6)],
        "Birthday Cake": lambda c: [rect(84, 300, 344, 150, 18, c[1], INK, 14), rect(124, 210, 264, 100, 18, c[3], INK, 14), path("M84 340 Q120 384 156 340 T228 340 T300 340 T372 340 T428 340", "none", c[0], 24), *[rect(x, 130, 22, 80, 6, c[2]) for x in (174, 245, 316)], *[path(f"M{x} 68 q26 34 0 50 q-26 -16 0 -50 Z", "#ffb03a", INK, 8) for x in (185, 256, 327)]],
    }


def objects():
    return {
        "Camera": lambda c: [rect(160, 108, 130, 70, 18, c[2]), rect(56, 156, 400, 272, 40, c[1], INK, 16), circle(256, 292, 100, c[3], INK, 16), circle(256, 292, 56, INK), circle(236, 272, 18, WHITE, "none", 0), circle(400, 210, 20, c[0])],
        "Clapper": lambda c: [rect(70, 214, 372, 240, 20, INK), polygon([(62, 140), (430, 72), (446, 154), (78, 222)], WHITE), path("M130 130 L170 204 M236 110 L276 184 M342 92 L382 166", "none", INK, 40), path("M110 290 H402 M110 356 H300", "none", c[0], 20)],
        "Music Note": lambda c: [path("M190 380 V110 L410 66 V340", "none", INK, 56), path("M190 380 V110 L410 66 V340", "none", c[1], 30), ellipse(146, 392, 70, 54, c[1], INK, 14, -18), ellipse(366, 350, 70, 54, c[1], INK, 14, -18)],
        "Headphones": lambda c: [path("M86 320 C86 60 426 60 426 320", "none", INK, 58), path("M86 320 C86 60 426 60 426 320", "none", c[2], 32), rect(58, 280, 104, 170, 46, c[1], INK, 14), rect(350, 280, 104, 170, 46, c[1], INK, 14)],
        "Microphone": lambda c: [path("M130 240 C130 410 382 410 382 240 M256 368 V450 M180 454 H332", "none", INK, 26), rect(182, 46, 148, 270, 74, c[1], INK, 16), path("M182 130 H240 M182 188 H240 M330 130 H272 M330 188 H272", "none", WHITE, 16)],
        "Light Bulb": lambda c: [path("M256 30 V60 M96 96 L124 120 M416 96 L388 120 M46 226 H86 M466 226 H426", "none", c[1], 24), path("M256 92 C342 92 396 154 396 228 C396 290 344 318 332 370 H180 C168 318 116 290 116 228 C116 154 170 92 256 92 Z", c[0], INK, 16), rect(186, 370, 140, 80, 26, "#aab3c5"), path("M192 398 H320 M192 424 H320", width=8), path("M214 370 V250 L256 290 L298 250 V370", width=10)],
        "Pin": lambda c: [ellipse(256, 450, 96, 28, c[3], INK, 10), path("M256 446 C190 360 112 282 112 194 C112 112 176 46 256 46 C336 46 400 112 400 194 C400 282 322 360 256 446 Z", c[1], INK, 16), circle(256, 194, 60, WHITE)],
        "Bell": lambda c: [circle(256, 424, 40, c[0]), path("M256 70 C170 70 138 150 138 226 C138 322 108 344 84 376 H428 C404 344 374 322 374 226 C374 150 342 70 256 70 Z", c[0], INK, 16), circle(256, 56, 24, c[0]), path("M66 190 C60 140 82 110 108 90 M446 190 C452 140 430 110 404 90", "none", c[2], 20)],
        "Lock": lambda c: [path("M160 246 V160 C160 40 352 40 352 160 V246", "none", INK, 56), path("M160 246 V160 C160 40 352 40 352 160 V246", "none", "#c9d4ea", 30), rect(96, 228, 320, 236, 40, c[0], INK, 16), circle(256, 326, 34, INK), rect(242, 340, 28, 66, 10, INK)],
        "Play Button": lambda c: [rect(44, 112, 424, 288, 80, c[1], INK, 16), polygon([(206, 176), (346, 256), (206, 336)], WHITE, INK, 14)],
        "Thumbs Up": lambda c: [rect(64, 228, 92, 220, 22, c[2]), path("M178 244 C240 196 244 130 248 76 C250 40 322 42 326 104 C328 144 314 184 306 210 H410 C462 210 464 270 430 282 C460 296 456 346 420 356 C444 376 430 418 396 420 C402 446 382 460 356 460 H260 C226 460 210 440 178 434 Z", c[0], INK, 16)],
        "Megaphone": lambda c: [path("M150 306 L190 444 H250 L220 306", c[2], INK, 14), polygon([(92, 196), (176, 196), (380, 72), (380, 420), (176, 306), (92, 306)], c[1], INK, 16), rect(380, 60, 46, 372, 22, c[0]), path("M450 176 L492 156 M454 246 H498 M450 316 L492 336", "none", c[2], 20)],
        "Rocket": lambda c: [path("M210 380 Q256 500 302 380 Z", "#ffb03a", INK, 10), polygon([(180, 270), (100, 390), (182, 372)], c[1]), polygon([(332, 270), (412, 390), (330, 372)], c[1]), path("M256 34 C346 104 364 240 330 390 H182 C148 240 166 104 256 34 Z", c[3], INK, 16), circle(256, 190, 50, c[2], INK, 14), path("M194 120 Q256 96 318 120", "none", c[1], 22)],
        "Clock": lambda c: [path("M120 84 L66 134 M392 84 L446 134", "none", INK, 40), circle(256, 272, 184, c[1], INK, 16), circle(256, 272, 142, WHITE), path("M256 272 V166 M256 272 L330 316", width=22), circle(256, 272, 16, c[1])],
        "Magnifier": lambda c: [path("M320 320 L444 444", "none", INK, 84), path("M320 320 L444 444", "none", c[1], 48), circle(214, 214, 150, c[3], INK, 36), path("M134 194 Q146 130 208 124", "none", WHITE, 24)],
        "Pencil": lambda c: [polygon([(60, 452), (94, 346), (166, 418)], "#f3d2ab"), polygon([(60, 452), (72, 415), (97, 440)], INK), polygon([(94, 346), (344, 96), (416, 168), (166, 418)], c[0], INK, 14), polygon([(344, 96), (388, 52), (460, 124), (416, 168)], c[1])],
        "Phone": lambda c: [rect(136, 40, 240, 432, 46, INK), rect(158, 82, 196, 328, 10, c[2]), circle(256, 442, 18, "#aab3c5"), heart(256, 240, 62, c[1])],
        "Game Pad": lambda c: [path("M148 148 H364 C440 148 486 260 470 360 C456 440 394 420 340 344 H172 C118 420 56 440 42 360 C26 260 72 148 148 148 Z", c[2], INK, 16), path("M124 238 H200 M162 200 V276", "none", INK, 30), circle(350, 214, 22, c[1]), circle(394, 260, 22, c[0])],
    }


def doodles():
    """Hand-drawn marks: the same stroke wobbled a little, as a pen would."""
    def wobble(seed, points, amount=7):
        r = rng("doodle", seed)
        jittered = [(x + r.uniform(-amount, amount), y + r.uniform(-amount, amount)) for x, y in points]
        d = f"M{jittered[0][0]:.1f} {jittered[0][1]:.1f}"
        for i in range(1, len(jittered) - 1):
            x, y = jittered[i]
            nx, ny = jittered[i + 1]
            d += f" Q{x:.1f} {y:.1f} {(x + nx) / 2:.1f} {(y + ny) / 2:.1f}"
        d += f" L{jittered[-1][0]:.1f} {jittered[-1][1]:.1f}"
        return d

    def ring(seed, turns, rx, ry):
        return wobble(seed, [(256 + rx * math.cos(t / 14 * math.tau - 2.2) * (1 + 0.03 * t / 14),
                              256 + ry * math.sin(t / 14 * math.tau - 2.2)) for t in range(int(14 * turns) + 1)])

    def pen(d, colour, width=24):
        return path(d, "none", colour, width)

    seq = lambda xs: [(x, y) for x, y in xs]
    out = {
        "Underline": lambda c: [pen(wobble("u1", seq((x, 290 - (x - 256) * 0.04) for x in range(50, 470, 60))), c[1], 30)],
        "Double Underline": lambda c: [pen(wobble("u2", seq((x, 250) for x in range(60, 460, 66))), c[2]), pen(wobble("u3", seq((x, 312) for x in range(100, 430, 66))), c[2])],
        "Squiggle": lambda c: [pen("M50 280 q34 -70 68 0 t68 0 t68 0 t68 0 t68 0 t68 0", c[1], 28)],
        "Zigzag": lambda c: [pen(wobble("z", [(50 + i * 58, 300 if i % 2 else 220) for i in range(8)], 4), c[0], 28)],
        "Circle It": lambda c: [pen(ring("c1", 1.12, 200, 120), c[1])],
        "Double Circle": lambda c: [pen(ring("c2", 2.05, 186, 156), c[2], 18)],
        "Scribble Fill": lambda c: [pen(wobble("s", [(80 + i * 26, 150 if i % 2 else 370) for i in range(15)], 16), c[1], 28)],
        "Tick Mark": lambda c: [pen(wobble("t", [(90, 270), (150, 324), (208, 392), (260, 300), (340, 200), (430, 110)], 4), c[2], 44)],
        "Cross Out": lambda c: [pen(wobble("x1", [(110, 112), (200, 196), (300, 300), (404, 404)], 5), c[1], 44), pen(wobble("x2", [(402, 108), (308, 204), (206, 306), (108, 400)], 5), c[1], 44)],
        "Emphasis": lambda c: [pen("M150 380 L96 326 M256 340 L256 248 M362 380 L416 326", c[1], 32)],
        "Sun Lines": lambda c: [pen(f"M{256 + 120 * math.cos(a):.0f} {256 + 120 * math.sin(a):.0f} L{256 + 204 * math.cos(a):.0f} {256 + 204 * math.sin(a):.0f}", c[0], 30) for a in [i * math.tau / 10 for i in range(10)]],
        "Brackets": lambda c: [pen(wobble("b1", [(176, 80), (102, 90), (92, 250), (104, 418), (180, 430)], 4), c[2], 30), pen(wobble("b2", [(336, 80), (410, 90), (420, 250), (408, 418), (332, 430)], 4), c[2], 30)],
        "Corners": lambda c: [pen("M60 170 V60 H170 M342 60 H452 V170 M452 342 V452 H342 M170 452 H60 V342", c[0], 34)],
        "Spiral": lambda c: [pen("M" + " L".join(f"{256 + (14 + t * 1.55) * math.cos(t * 0.17):.1f} {256 + (14 + t * 1.55) * math.sin(t * 0.17):.1f}" for t in range(0, 122, 2)), c[1], 22)],
        "Lightning Lines": lambda c: [pen("M120 100 L200 230 L140 230 L220 420", c[0], 26), pen("M300 100 L380 230 L320 230 L400 420", c[0], 26)],
        "Cloud Outline": lambda c: [pen("M130 356 C50 356 40 250 116 236 C110 144 238 118 276 184 C330 144 416 184 398 248 C482 244 488 356 400 356 Z", c[2], 24)],
        "Heart Sketch": lambda c: [pen("M256 420 C90 310 60 210 120 150 C180 92 250 150 256 200 C262 140 340 96 396 150 C460 214 410 320 250 424", c[1], 24)],
        "Star Sketch": lambda c: [pen(wobble("st", [(256, 56), (306, 200), (466, 206), (340, 300), (388, 456), (256, 366), (124, 456), (172, 300), (46, 206), (206, 200), (262, 60)], 6), c[0], 20)],
        "Question Mark": lambda c: word("?", 256, 256, 220, 390, c[2], 0.3),
        "Exclaim Mark": lambda c: word("!!", 256, 256, 260, 390, c[1], 0.3),
    }
    return out


def frames():
    def tape(c, turn, pattern, colour):
        out = [polygon([(40, 196), (472, 196), (456, 228), (474, 258), (456, 288), (472, 316), (40, 316), (56, 284), (38, 256), (56, 226)], colour, "none", 0)]
        if pattern == "stripes":
            out += [path(f"M{x} 196 L{x - 70} 316", "none", WHITE, 22) for x in range(150, 470, 64)]
        elif pattern == "dots":
            out += [circle(x, y, 13, WHITE, "none", 0) for x in range(94, 450, 58) for y in (228, 284)]
        elif pattern == "grid":
            out += [path(f"M{x} 198 V314", "none", WHITE, 6) for x in range(100, 450, 42)] + [path("M48 236 H464 M48 278 H464", "none", WHITE, 6)]
        return [(f'{e[0]} transform="rotate({turn} 256 256)"', e[1], e[2], e[3]) for e in out]

    frame = lambda outer, hole, fill: path(f"{outer} {hole}", fill, INK, 12)
    return {
        "Tape Plain": lambda c: tape(c, -8, "", c[0]), "Tape Stripes": lambda c: tape(c, 10, "stripes", c[1]),
        "Tape Dots": lambda c: tape(c, -16, "dots", c[2]), "Tape Grid": lambda c: tape(c, 5, "grid", c[1]),
        "Instant Frame": lambda c: [frame("M66 36 H446 V476 H66 Z", "M94 66 V370 H418 V66 Z", c[3]), *word("MEMORY", 256, 424, 290, 52, c[1])],
        "Corner Mounts": lambda c: [polygon(p, c[1]) for p in ([(40, 40), (150, 40), (40, 150)], [(472, 40), (362, 40), (472, 150)], [(40, 472), (150, 472), (40, 362)], [(472, 472), (362, 472), (472, 362)])],
        "Round Frame": lambda c: [path("M256 30 a226 226 0 1 0 0.1 0 Z M256 82 a174 174 0 1 1 -0.1 0 Z", c[0], INK, 12)],
        "Scallop Frame": lambda c: [circle(256 + 200 * math.cos(i * math.tau / 18), 256 + 200 * math.sin(i * math.tau / 18), 38, c[i % 2], INK, 10) for i in range(18)],
        "Box Frame": lambda c: [frame("M50 90 H462 V422 H50 Z", "M94 134 V378 H418 V134 Z", c[2])],
        "Price Tag": lambda c: [path("M60 256 L180 116 H440 Q466 116 466 142 V370 Q466 396 440 396 H180 Z", c[0], INK, 16), circle(150, 256, 26, WHITE), *word("SALE", 316, 256, 230, 90, c[1], 0.32)],
        "Bookmark": lambda c: [path("M140 40 H372 V472 L256 376 L140 472 Z", c[1], INK, 16), star(256, 186, 5, 72, 32, c[0])],
        "Sticky Note": lambda c: [polygon([(62, 62), (450, 62), (450, 362), (362, 450), (62, 450)], c[0], INK, 14), polygon([(450, 362), (362, 362), (362, 450)], c[3]), path("M126 160 H386 M126 232 H386 M126 304 H290", "none", INK, 14)],
        "Film Strip": lambda c: [rect(36, 120, 440, 272, 16, INK), *[rect(x, y, 34, 30, 6, WHITE, "none", 0) for x in range(58, 440, 62) for y in (138, 344)], rect(66, 186, 182, 140, 8, c[2], "none", 0), rect(264, 186, 182, 140, 8, c[1], "none", 0)],
        "Banner Flag": lambda c: [path("M44 134 Q256 196 468 134", width=12), *[polygon([(x - 34, y), (x + 34, y), (x, y + 96)], c[i % 3]) for i, (x, y) in enumerate(((92, 146), (174, 162), (256, 168), (338, 162), (420, 146)))]],
    }


def numbers():
    out = {}
    shapes = ("circle", "square", "burst", "drop")
    for index, value in enumerate([str(n) for n in range(0, 13)]):
        shape = shapes[index % 4]

        def design(c, value=value, shape=shape):
            if shape == "circle":
                back = circle(256, 256, 200, c[1], INK, 16)
            elif shape == "square":
                back = rect(66, 66, 380, 380, 90, c[2], INK, 16, -6)
            elif shape == "burst":
                back = star(256, 256, 14, 224, 178, c[0])
            else:
                back = path("M256 36 C370 170 450 230 450 312 C450 410 362 476 256 476 C150 476 62 410 62 312 C62 230 142 170 256 36 Z", c[1], INK, 16)
            cy = 310 if shape == "drop" else 256
            return [back, *word(value, 256, cy, 240, 200, WHITE, 0.32)]

        out[f"Number {value}"] = design
    return out


CATEGORIES = {
    "Faces": faces, "Hearts": hearts, "Stars": stars, "Arrows": arrows, "Bubbles": bubbles, "Words": words,
    "Weather": weather, "Nature": nature, "Food": food, "Party": party, "Objects": objects,
    "Doodles": doodles, "Frames": frames, "Numbers": numbers,
}


def designs() -> list[tuple[str, str, object]]:
    return [(category, name, draw) for category, make in CATEGORIES.items() for name, draw in make().items()]


def build(out: Path) -> list[dict]:
    """Writes every design in every colourway under `out`."""
    made = []
    for category, name, draw in designs():
        for palette_name, colours in PALETTES.items():
            label = name.title() if name.isupper() else name
            ident = f"{slug(category)}-{slug(name) or 'mark'}-{palette_name}"
            if name in ("#1", "100%", "?!"):
                ident = f"{slug(category)}-{ {'#1': 'number-one', '100%': 'hundred', '?!': 'what'}[name]}-{palette_name}"
            file = f"{slug(category)}/{ident}.svg"
            write_text(out / file, svg(draw(colours)))
            made.append({"id": ident, "name": label, "category": category, "file": file})
    return made
