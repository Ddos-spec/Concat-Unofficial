# SPDX-License-Identifier: AGPL-3.0-or-later
# SPDX-FileCopyrightText: 2026 CipCit contributors
"""Colour looks as `.cube` tables, each wrapped in an effect package. CC0-1.0.

Every look is a recipe of grading moves written out below; the table is that
recipe applied to the identity cube. Tables are sampled in the display
encoding, which is what the looks' shader hands them.
"""

from __future__ import annotations

from pathlib import Path

import numpy as np

from common import AUTHOR, slug, toml_string, write_text

SIZE = 17
LUMA = np.array([0.2126, 0.7152, 0.0722])

SHADER = """// The table, carried past its ends, and nothing else; the host mixes it
// by intensity.
fn effect(uv: vec2<f32>) -> vec4<f32> {
    let c = sample(uv);
    return vec4<f32>(look(c.rgb), c.a);
}
"""


def identity() -> np.ndarray:
    axis = np.linspace(0.0, 1.0, SIZE)
    b, g, r = np.meshgrid(axis, axis, axis, indexing="ij")
    return np.stack((r, g, b), axis=-1)


def luma(c: np.ndarray) -> np.ndarray:
    return (c @ LUMA)[..., None]


def hue_of(c: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    """Hue in turns and chroma."""
    high = c.max(axis=-1)
    low = c.min(axis=-1)
    chroma = high - low
    safe = np.where(chroma == 0, 1.0, chroma)
    r, g, b = c[..., 0], c[..., 1], c[..., 2]
    hue = np.where(high == r, ((g - b) / safe) % 6, np.where(high == g, (b - r) / safe + 2, (r - g) / safe + 4))
    return hue / 6.0, chroma


def hue_weight(hue: np.ndarray, centre: float, width: float) -> np.ndarray:
    distance = np.abs((hue - centre / 360.0 + 0.5) % 1.0 - 0.5) * 360.0
    return np.clip(1.0 - distance / width, 0.0, 1.0)


def rotate_hue(c: np.ndarray, degrees: np.ndarray) -> np.ndarray:
    """Turns the chroma about the grey axis, keeping luma."""
    angle = np.radians(degrees)
    y = luma(c)[..., 0]
    u = -0.1146 * c[..., 0] - 0.3854 * c[..., 1] + 0.5 * c[..., 2]
    v = 0.5 * c[..., 0] - 0.4542 * c[..., 1] - 0.0458 * c[..., 2]
    cos, sin = np.cos(angle), np.sin(angle)
    u2 = u * cos - v * sin
    v2 = u * sin + v * cos
    return np.stack((y + 1.5748 * v2, y - 0.1873 * u2 - 0.4681 * v2, y + 1.8556 * u2), axis=-1)


def table(look: dict) -> np.ndarray:
    """The look's recipe over the identity cube, in a fixed order."""
    c = identity()
    if "mono" in look:
        mix = np.array(look["mono"], dtype=float)
        c = np.repeat((c @ (mix / mix.sum()))[..., None], 3, axis=-1)
    # white balance: warm is positive, magenta is positive
    temp = look.get("temp", 0.0)
    tint = look.get("tint", 0.0)
    if temp or tint:
        gain = np.array([1 + 0.16 * temp + 0.05 * tint, 1 - 0.09 * tint, 1 - 0.16 * temp + 0.05 * tint])
        c = c * (gain / (gain @ LUMA))
    if look.get("exposure"):
        c = 1.0 - (1.0 - np.clip(c, 0, 1)) ** (2 ** look["exposure"])
    c = np.clip(c, 0.0, 1.0)
    # hue moves: (centre°, width°, turn°, saturation ×, luma shift)
    for centre, width, turn, gain, lift in look.get("hues", []):
        hue, chroma = hue_of(np.clip(c, 0, 1))
        weight = hue_weight(hue, centre, width) * np.clip(chroma * 4, 0, 1)
        c = rotate_hue(c, weight * turn)
        y = luma(c)
        c = y + (c - y) * (1 + weight[..., None] * (gain - 1)) + (weight * lift)[..., None]
        c = np.clip(c, 0.0, 1.0)
    contrast = look.get("contrast", 0.0)
    if contrast:
        curve = c * c * (3 - 2 * c)
        c = c + (curve - c) * contrast
    lift = np.array(look.get("lift", (0, 0, 0)), dtype=float)
    gamma = np.array(look.get("gamma", (1, 1, 1)), dtype=float)
    gain = np.array(look.get("gain", (1, 1, 1)), dtype=float)
    c = np.clip(c * gain + lift * (1 - c), 0.0, 1.0) ** (1.0 / gamma)
    saturation = look.get("sat", 1.0)
    vibrance = look.get("vibrance", 0.0)
    if saturation != 1.0 or vibrance:
        y = luma(c)
        spread = c.max(axis=-1, keepdims=True) - c.min(axis=-1, keepdims=True)
        c = np.clip(y + (c - y) * (saturation + vibrance * (1 - spread)), 0, 1)
    y = luma(c)
    for key, weight in (("shadows", (1 - y) ** 2), ("mids", 4 * y * (1 - y)), ("highs", y**2)):
        if key in look:
            colour = np.array(look[key][0], dtype=float) / 255.0
            offset = colour - colour @ LUMA
            c = c + offset * weight * look[key][1]
    c = np.clip(c, 0.0, 1.0)
    fade = look.get("fade", 0.0)
    roll = look.get("roll", 0.0)
    if fade or roll:
        c = fade + c * (1.0 - fade - roll)
    return np.clip(c, 0.0, 1.0)


def cube_text(name: str, values: np.ndarray) -> str:
    rows = values.reshape(-1, 3)
    head = f'TITLE "{name}"\nLUT_3D_SIZE {SIZE}\n'
    return head + "".join(f"{r:.5f} {g:.5f} {b:.5f}\n" for r, g, b in rows)


# The looks, by shelf. A shelf named like one the app already has joins it.
TEAL, ORANGE, GOLD, BLUE = (20, 150, 170), (255, 140, 60), (255, 200, 90), (50, 90, 220)
CYAN, MAGENTA, VIOLET, ROSE = (0, 220, 255), (255, 40, 180), (130, 70, 220), (255, 130, 160)
SEPIA, OLIVE, CREAM, NAVY = (160, 110, 60), (120, 130, 50), (255, 235, 195), (20, 40, 100)
FOREST, RUST, PEACH, ICE = (30, 110, 70), (180, 80, 40), (255, 175, 140), (170, 215, 255)

SKIN = (25, 45)

LOOKS: dict[str, dict[str, dict]] = {
    "Cinematic": {
        "Harbor Teal": dict(contrast=0.35, shadows=(TEAL, 0.28), highs=(ORANGE, 0.14), sat=0.95),
        "Blockbuster": dict(contrast=0.5, shadows=(TEAL, 0.38), highs=(ORANGE, 0.26), hues=[(210, 90, -12, 1.15, 0), (*SKIN, 0, 1.12, 0)], sat=1.02),
        "Silver Screen": dict(contrast=0.42, sat=0.68, shadows=(NAVY, 0.16), highs=(CREAM, 0.1), roll=0.03),
        "Desert Epic": dict(temp=0.35, contrast=0.3, hues=[(215, 80, -20, 0.8, 0)], highs=(GOLD, 0.22), shadows=(RUST, 0.1)),
        "Cold Thriller": dict(temp=-0.4, tint=-0.12, contrast=0.4, sat=0.72, shadows=(TEAL, 0.22), exposure=-0.12),
        "Amber Drama": dict(temp=0.28, contrast=0.38, sat=0.86, shadows=(SEPIA, 0.2), fade=0.02),
        "Green Code": dict(tint=-0.45, contrast=0.4, sat=0.6, shadows=(FOREST, 0.3), mids=((60, 200, 90), 0.08), exposure=-0.1),
        "Bleak Winter": dict(temp=-0.25, sat=0.45, contrast=0.25, lift=(0.02, 0.03, 0.05), roll=0.04),
        "Indie Matte": dict(fade=0.07, roll=0.04, contrast=0.22, sat=0.88, shadows=(NAVY, 0.14), highs=(PEACH, 0.12)),
        "Crimson Tale": dict(contrast=0.45, sat=0.8, hues=[(0, 50, 0, 1.45, -0.02), (120, 80, 0, 0.45, 0), (220, 80, 0, 0.55, 0)]),
        "Night Heist": dict(exposure=-0.2, contrast=0.35, shadows=(NAVY, 0.3), highs=(GOLD, 0.2), sat=0.92),
    },
    "Portrait": {
        "Peach Skin": dict(exposure=0.1, hues=[(*SKIN, -4, 1.05, 0.035)], highs=(PEACH, 0.14), contrast=0.08),
        "Porcelain": dict(exposure=0.18, sat=0.9, hues=[(*SKIN, 0, 0.85, 0.05)], highs=(ICE, 0.08), fade=0.02),
        "Sun Kissed": dict(temp=0.22, hues=[(*SKIN, -3, 1.18, 0.01)], mids=(ORANGE, 0.08), contrast=0.12),
        "Rose Blush": dict(tint=0.18, highs=(ROSE, 0.14), shadows=(VIOLET, 0.08), exposure=0.08),
        "Studio Soft": dict(contrast=-0.18, lift=(0.035, 0.03, 0.03), sat=0.96, exposure=0.08),
        "Honey Tan": dict(temp=0.18, hues=[(*SKIN, 4, 1.22, -0.03)], shadows=(SEPIA, 0.12), contrast=0.2),
        "Clear Face": dict(vibrance=0.18, exposure=0.12, hues=[(5, 30, 6, 0.85, 0.02)], contrast=0.1),
        "Editorial": dict(sat=0.82, contrast=0.3, hues=[(*SKIN, 0, 1.12, 0)], shadows=(TEAL, 0.08)),
        "Morning Face": dict(temp=0.1, exposure=0.15, highs=(CREAM, 0.16), fade=0.035, contrast=0.05),
        "Mocha": dict(sat=0.78, mids=(SEPIA, 0.14), contrast=0.18, fade=0.025),
    },
    "Scenery": {
        "Alpine Air": dict(temp=-0.12, contrast=0.28, vibrance=0.3, hues=[(215, 70, 0, 1.25, -0.02)]),
        "Deep Forest": dict(hues=[(110, 80, 12, 1.2, -0.03), (65, 45, 25, 1.0, -0.02)], contrast=0.25, shadows=(FOREST, 0.12)),
        "Ocean Blue": dict(hues=[(200, 70, 8, 1.4, -0.02), (175, 45, 12, 1.2, 0)], contrast=0.2, temp=-0.08),
        "Autumn Trail": dict(hues=[(100, 75, -55, 1.15, 0), (55, 40, -18, 1.25, 0)], temp=0.14, contrast=0.22),
        "Spring Meadow": dict(hues=[(100, 80, -6, 1.3, 0.04)], exposure=0.1, vibrance=0.2, highs=(CREAM, 0.08)),
        "Canyon": dict(temp=0.25, hues=[(20, 40, -4, 1.35, -0.02), (210, 70, -10, 1.15, -0.03)], contrast=0.3),
        "Sunset Glow": dict(temp=0.3, tint=0.14, highs=(ORANGE, 0.24), shadows=(VIOLET, 0.2), sat=1.12),
        "Overcast Lift": dict(exposure=0.14, contrast=0.3, vibrance=0.35, temp=0.08),
        "Snowfield": dict(temp=-0.18, exposure=0.12, highs=(ICE, 0.14), sat=0.9, contrast=0.15),
        "Jungle Mist": dict(fade=0.06, hues=[(105, 90, 24, 0.9, 0)], shadows=(TEAL, 0.2), highs=(CREAM, 0.1)),
        "Lavender Field": dict(hues=[(255, 80, 16, 1.35, 0.02), (100, 70, -10, 0.75, 0)], tint=0.1, exposure=0.06),
    },
    "Food": {
        "Fresh Plate": dict(exposure=0.1, vibrance=0.3, contrast=0.18, hues=[(110, 60, 0, 1.15, 0.02)]),
        "Warm Bakery": dict(temp=0.3, mids=(GOLD, 0.1), contrast=0.2, sat=1.08),
        "Ripe Red": dict(hues=[(0, 40, 0, 1.35, -0.015), (50, 30, 0, 1.15, 0)], contrast=0.22),
        "Cafe Brown": dict(temp=0.18, sat=0.72, shadows=(SEPIA, 0.3), mids=(SEPIA, 0.1), contrast=0.32, fade=0.03),
        "Crisp Salad": dict(temp=-0.06, hues=[(95, 60, 6, 1.35, 0.03)], exposure=0.14, contrast=0.12),
        "Street Stall": dict(temp=0.2, contrast=0.38, vibrance=0.25, shadows=(NAVY, 0.12)),
        "Dessert": dict(exposure=0.16, tint=0.12, highs=(ROSE, 0.1), sat=1.1, fade=0.015),
        "Dark Table": dict(exposure=-0.22, contrast=0.45, hues=[(*SKIN, 0, 1.2, 0.01)], sat=0.94),
        "Citrus": dict(hues=[(38, 35, 0, 1.3, 0.02), (58, 30, -4, 1.3, 0.02)], exposure=0.08, vibrance=0.15),
    },
    "Film": {
        "Slide 64": dict(contrast=0.4, sat=1.18, temp=0.06, hues=[(215, 70, -6, 1.1, -0.03)]),
        "Negative 160": dict(contrast=-0.06, fade=0.035, sat=0.92, shadows=(TEAL, 0.1), highs=(PEACH, 0.12)),
        "Negative 400": dict(contrast=0.14, fade=0.045, hues=[(110, 70, 14, 0.82, 0)], temp=0.1, shadows=(FOREST, 0.12)),
        "Tungsten 500": dict(temp=-0.3, highs=(ORANGE, 0.16), shadows=(TEAL, 0.24), fade=0.03, contrast=0.2),
        "Expired Roll": dict(fade=0.09, roll=0.05, tint=0.22, shadows=(FOREST, 0.2), highs=(GOLD, 0.2), sat=0.84),
        "Cross Process": dict(gamma=(1.12, 1.04, 0.82), contrast=0.42, shadows=(NAVY, 0.2), highs=((230, 255, 130), 0.18)),
        "Instant Print": dict(fade=0.1, roll=0.03, temp=0.14, sat=0.9, highs=(CREAM, 0.2), shadows=(NAVY, 0.1)),
        "Print Stock": dict(contrast=0.48, shadows=(TEAL, 0.16), highs=(CREAM, 0.14), sat=1.04, roll=0.02),
        "Pastel Neg": dict(exposure=0.2, contrast=-0.14, sat=0.86, fade=0.05, mids=(ICE, 0.05)),
        "Redscale": dict(temp=0.7, sat=0.75, shadows=(RUST, 0.35), highs=(GOLD, 0.25), contrast=0.25),
    },
    "Retro": {
        "1950s Color": dict(sat=1.25, temp=0.12, fade=0.05, hues=[(0, 45, 6, 1.1, 0), (200, 70, -18, 1.0, 0)]),
        "1960s Postcard": dict(sat=1.15, fade=0.06, highs=(CREAM, 0.22), hues=[(190, 60, -10, 1.3, 0.03)]),
        "1970s Sofa": dict(temp=0.34, sat=0.82, shadows=(OLIVE, 0.26), highs=(GOLD, 0.2), fade=0.05),
        "1980s Tape": dict(tint=0.2, fade=0.08, contrast=0.12, shadows=(VIOLET, 0.18), highs=(CYAN, 0.1), sat=1.05),
        "1990s Camcorder": dict(temp=-0.1, tint=-0.14, fade=0.07, roll=0.05, sat=0.88, gamma=(1.05, 1.05, 1.0)),
        "Y2K Gloss": dict(exposure=0.16, contrast=0.3, highs=(ICE, 0.22), shadows=(BLUE, 0.14), sat=1.1),
        "Old Sepia": dict(mono=(0.3, 0.6, 0.1), shadows=(SEPIA, 0.34), mids=(SEPIA, 0.28), highs=(CREAM, 0.24), fade=0.05),
        "Faded Album": dict(fade=0.12, roll=0.06, sat=0.64, temp=0.2, contrast=0.1),
        "Polar Print": dict(fade=0.06, temp=-0.14, tint=0.08, sat=0.82, highs=(ROSE, 0.1)),
        "Vinyl Sleeve": dict(contrast=0.3, gamma=(1.04, 0.98, 0.94), shadows=(NAVY, 0.22), highs=(PEACH, 0.2), sat=1.08),
    },
    "Black & White": {
        "Pure Grey": dict(mono=(0.21, 0.72, 0.07)),
        "Red Filter": dict(mono=(0.75, 0.22, 0.03), contrast=0.35),
        "Yellow Filter": dict(mono=(0.5, 0.45, 0.05), contrast=0.22),
        "Green Filter": dict(mono=(0.15, 0.75, 0.1), contrast=0.18),
        "Blue Filter": dict(mono=(0.08, 0.22, 0.7), contrast=0.15),
        "Hard Noir": dict(mono=(0.35, 0.55, 0.1), contrast=0.8, exposure=-0.12),
        "Soft Silver": dict(mono=(0.3, 0.6, 0.1), contrast=-0.12, fade=0.05, highs=(ICE, 0.06)),
        "Warm Tone": dict(mono=(0.3, 0.59, 0.11), shadows=(SEPIA, 0.14), mids=(SEPIA, 0.09), contrast=0.2),
        "Cool Selenium": dict(mono=(0.25, 0.65, 0.1), shadows=((80, 60, 120), 0.16), contrast=0.3),
        "Cyanotype": dict(mono=(0.3, 0.59, 0.11), shadows=(NAVY, 0.4), mids=((40, 120, 190), 0.3), highs=(ICE, 0.14)),
        "High Key": dict(mono=(0.3, 0.6, 0.1), exposure=0.4, contrast=-0.1),
        "Low Key": dict(mono=(0.4, 0.5, 0.1), exposure=-0.4, contrast=0.45),
    },
    "Tone": {
        "Gold Wash": dict(mids=(GOLD, 0.2), highs=(GOLD, 0.14), contrast=0.12),
        "Sea Glass": dict(mids=((90, 200, 180), 0.14), fade=0.03, sat=0.92),
        "Indigo": dict(shadows=(VIOLET, 0.28), mids=(BLUE, 0.1), contrast=0.22),
        "Rose Gold": dict(highs=(ROSE, 0.2), mids=(PEACH, 0.12), shadows=(SEPIA, 0.1)),
        "Olive Drab": dict(shadows=(OLIVE, 0.28), mids=(OLIVE, 0.14), sat=0.72, contrast=0.2),
        "Rust": dict(shadows=(RUST, 0.26), highs=(PEACH, 0.14), sat=0.88, contrast=0.24),
        "Glacier": dict(mids=(ICE, 0.16), shadows=(NAVY, 0.2), sat=0.82, exposure=0.08),
        "Plum": dict(shadows=((110, 30, 100), 0.3), highs=(PEACH, 0.1), contrast=0.18),
        "Sand": dict(mids=(CREAM, 0.14), sat=0.7, fade=0.04, temp=0.14),
        "Pine": dict(shadows=(FOREST, 0.32), highs=(CREAM, 0.12), sat=0.86, contrast=0.2),
    },
    "Vibe": {
        "Neon Nights": dict(shadows=(VIOLET, 0.34), highs=(CYAN, 0.2), contrast=0.35, sat=1.2),
        "Synth Pink": dict(shadows=(NAVY, 0.3), mids=(MAGENTA, 0.14), highs=(PEACH, 0.16), sat=1.15),
        "Cyber Teal": dict(shadows=(TEAL, 0.34), highs=(MAGENTA, 0.16), contrast=0.4, hues=[(120, 80, 45, 0.8, 0)]),
        "Toxic": dict(mids=((120, 255, 40), 0.14), shadows=(NAVY, 0.28), contrast=0.4, sat=1.1),
        "Vapor Dream": dict(fade=0.08, shadows=(VIOLET, 0.24), highs=(CYAN, 0.22), mids=(ROSE, 0.08)),
        "Club Red": dict(mids=((255, 30, 50), 0.18), contrast=0.42, sat=0.95, exposure=-0.08),
        "Ultraviolet": dict(temp=-0.2, tint=0.45, shadows=(VIOLET, 0.3), sat=1.15, contrast=0.25),
        "Sodium Lamp": dict(temp=0.55, tint=-0.1, sat=0.7, shadows=(NAVY, 0.14), mids=(ORANGE, 0.16), contrast=0.3),
        "Aurora": dict(shadows=(NAVY, 0.3), mids=((30, 220, 150), 0.12), highs=(VIOLET, 0.16), vibrance=0.3),
        "Candlelight": dict(temp=0.6, exposure=-0.14, shadows=(RUST, 0.2), highs=(GOLD, 0.2), contrast=0.18),
    },
    "Clean": {
        "Bright Room": dict(exposure=0.22, contrast=0.08, vibrance=0.1),
        "True Punch": dict(contrast=0.3, vibrance=0.25),
        "Gentle Pop": dict(vibrance=0.35, exposure=0.06),
        "Neutral Lift": dict(lift=(0.04, 0.04, 0.04), exposure=0.08),
        "Deep Black": dict(contrast=0.3, gamma=(0.92, 0.92, 0.92)),
        "Airy": dict(exposure=0.3, contrast=-0.1, highs=(ICE, 0.08), sat=0.95),
        "Creator": dict(contrast=0.2, vibrance=0.2, temp=0.07, hues=[(*SKIN, 0, 1.05, 0.015)]),
        "Product Shot": dict(temp=-0.1, exposure=0.1, contrast=0.42, gamma=(1.06, 1.06, 1.08), highs=(ICE, 0.05)),
        "Soft Matte": dict(fade=0.055, roll=0.035, contrast=0.12, vibrance=0.12),
    },
    "Everyday": {
        "Golden Commute": dict(temp=0.22, highs=(GOLD, 0.18), contrast=0.18, vibrance=0.15),
        "Blue Hour": dict(temp=-0.3, shadows=(BLUE, 0.2), highs=(PEACH, 0.1), exposure=-0.06),
        "Rainy Day": dict(temp=-0.16, sat=0.78, fade=0.04, contrast=0.1, shadows=(TEAL, 0.14)),
        "Weekend": dict(vibrance=0.32, temp=0.1, contrast=0.16, highs=(CREAM, 0.1)),
        "Road Trip": dict(temp=0.16, hues=[(210, 70, -16, 1.15, 0)], contrast=0.3, fade=0.025),
        "City Walk": dict(contrast=0.34, sat=0.86, shadows=(NAVY, 0.16), highs=(PEACH, 0.08)),
        "Beach Day": dict(exposure=0.14, hues=[(195, 60, -6, 1.3, 0.02), (45, 40, 0, 1.12, 0.02)], temp=0.08),
        "Cozy Home": dict(temp=0.26, contrast=0.08, fade=0.035, shadows=(SEPIA, 0.14)),
        "Party Snap": dict(vibrance=0.35, contrast=0.32, tint=0.08, exposure=0.06),
    },
}


def specs() -> list[dict]:
    out = []
    order = 100
    for category, looks in LOOKS.items():
        for name, recipe in looks.items():
            out.append({
                "id": f"{AUTHOR}.lut-{slug(category)}-{slug(name)}",
                "name": name,
                "category": category,
                "order": order,
                "look": recipe,
            })
            order += 1
    return out


def manifest(spec: dict) -> str:
    return (
        "format = 2\n\n[effect]\n"
        f"id = {toml_string(spec['id'])}\n"
        f"name = {toml_string(spec['name'])}\n"
        'kind = "filter"\n'
        f"category = {toml_string(spec['category'])}\n"
        f"order = {spec['order']}\n"
        f"description = {toml_string(spec['category'] + ' colour table, CC0.')}\n\n"
        '[lut]\nfile = "look.cube"\n\n'
        '[wgsl]\nentry = "effect.wgsl"\nspace = "display"\n'
    )


def build(out: Path) -> list[dict]:
    """Writes one package folder per look under `out`."""
    made = []
    for spec in specs():
        folder = out / spec["id"]
        write_text(folder / "effect.toml", manifest(spec))
        write_text(folder / "effect.wgsl", SHADER)
        write_text(folder / "look.cube", cube_text(spec["name"], table(spec["look"])))
        made.append({"id": spec["id"], "name": spec["name"], "category": spec["category"], "kind": "filter"})
    return made
