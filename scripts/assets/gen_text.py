# SPDX-License-Identifier: AGPL-3.0-or-later
# SPDX-FileCopyrightText: 2026 CipCit contributors
"""Title looks in the app's own preset format. CC0-1.0.

A look is a treatment (outline, box, neon, ...) in one of its colourways, set
in a face that suits it. Faces are either built into the app or fetched with
the pack (fetch.json); a preset that needs a fetched face names its file.
"""

from __future__ import annotations

from pathlib import Path

from common import AUTHOR, slug, toml_string, write_text

#: Faces the app already carries (concat-text/fonts), by family.
BUNDLED = {
    "Abril Fatface", "Anton", "Archivo Black", "Atomic Age", "Bangers", "Bebas Neue", "Black Ops One",
    "Bungee Hairline", "Caveat Brush", "DM Serif Display", "Emilys Candy", "Frijole", "Germania One",
    "Google Sans Code", "Hammersmith One", "Hanken Grotesk", "Inter", "Lobster", "Londrina Solid",
    "Montserrat", "Mystery Quest", "Pacifico", "Permanent Marker", "Pixelify Sans", "Rubik Scribble",
    "Secular One", "Shadows Into Light Two", "Space Grotesk", "Staatliches", "Zen Tokyo Zoo",
}


def look(font, weight=400, size=0.085, color="#ffffff", **style):
    return {"fontFamily": font, "fontWeight": weight, "fontSize": size, "color": color, **style}


def outlined(font, fill, edge, width=0.007, weight=400, **extra):
    return look(font, weight, color=fill, strokeColor=edge, strokeWidth=width, shadow=False, **extra)


def boxed(font, ink, box, weight=700, radius=0.012, **extra):
    return look(font, weight, color=ink, background=box, backgroundRadius=radius, shadow=False, **extra)


def neon(font, tube, glow, weight=400, **extra):
    return look(font, weight, color=tube, strokeColor=glow, strokeWidth=0.0045, shadow=True, **extra)


def keyword(style, content, word, colour, **run):
    """A title with one of its words picked out."""
    start = content.index(word)
    return {**style, "content": content, "runs": [{"start": start, "end": start + len(word), "color": colour, **run}]}


# group -> [(name, style, extras)]
def catalogue() -> list[tuple[str, str, dict, dict]]:
    out: list[tuple[str, str, dict, dict]] = []

    def add(group, name, style, **extras):
        out.append((group, name, style, extras))

    # Captions: heavy, readable over anything, the ones short video lives on.
    for name, font, weight, fill, edge in (
        ("Caption White", "Poppins", 900, "#ffffff", "#000000"),
        ("Caption Lemon", "Poppins", 900, "#ffe94a", "#000000"),
        ("Caption Lime", "Montserrat", 900, "#b6ff3c", "#0b1d00"),
        ("Caption Sky", "Montserrat", 900, "#57d7ff", "#04223a"),
        ("Caption Coral", "Poppins", 900, "#ff6f61", "#ffffff"),
        ("Caption Grape", "Poppins", 900, "#b98cff", "#1c0f3a"),
        ("Caption Impact", "Anton", 400, "#ffffff", "#000000"),
        ("Caption Gold", "Anton", 400, "#ffd23f", "#2b1a00"),
        ("Caption Bubble", "Lilita One", 400, "#ffffff", "#ff4f8b"),
        ("Caption Toon", "Luckiest Guy", 400, "#fff04a", "#1a1a1a"),
        ("Caption Mint", "Titan One", 400, "#8dffd4", "#063b2b"),
        ("Caption Cherry", "Titan One", 400, "#ffffff", "#c4123f"),
    ):
        add("caption", name, outlined(font, fill, edge, 0.008, weight, content="say it loud"), offsetY=0.28)

    for name, font, weight, base, pick, colour in (
        ("Keyword Yellow", "Poppins", 900, "#ffffff", "BEST", "#ffe23f"),
        ("Keyword Green", "Poppins", 900, "#ffffff", "BEST", "#3dff8a"),
        ("Keyword Red", "Anton", 400, "#ffffff", "BEST", "#ff3b3b"),
        ("Keyword Cyan", "Anton", 400, "#ffffff", "BEST", "#37e8ff"),
        ("Keyword Pink", "Lilita One", 400, "#ffffff", "BEST", "#ff62c4"),
        ("Keyword Orange", "Montserrat", 900, "#ffffff", "BEST", "#ff9a2e"),
    ):
        style = keyword(outlined(font, base, "#000000", 0.008, weight), "THE BEST PART", pick, colour)
        add("caption", name, style, offsetY=0.28)

    for name, font, ink, box in (
        ("Box Black", "Inter", "#ffffff", "#000000e0"), ("Box White", "Inter", "#111111", "#fffffff0"),
        ("Box Sun", "Archivo Black", "#181200", "#ffd60a"), ("Box Tomato", "Archivo Black", "#ffffff", "#e8422c"),
        ("Box Cobalt", "Space Grotesk", "#ffffff", "#2448e8"), ("Box Forest", "Space Grotesk", "#eaffef", "#0f6b45"),
        ("Box Lilac", "Secular One", "#2a1247", "#d9c2ff"), ("Box Peach", "Secular One", "#4a1c0c", "#ffc9a8"),
        ("Box Glass", "Montserrat", "#ffffff", "#ffffff33"), ("Box Smoke", "Montserrat", "#ffffff", "#20242c99"),
    ):
        add("boxed", name, boxed(font, ink, box, content="quick note"), offsetY=0.28)

    for name, font, ink, box in (
        ("Pill Candy", "Lilita One", "#ffffff", "#ff4f9a"), ("Pill Ocean", "Lilita One", "#ffffff", "#0a84ff"),
        ("Pill Lime", "Titan One", "#14240a", "#c3f53c"), ("Pill Night", "Poppins", "#ffffff", "#141428ee"),
        ("Pill Cream", "Chewy", "#5a3418", "#fff0d0"), ("Pill Grape", "Chewy", "#ffffff", "#7b3fe4"),
    ):
        add("boxed", name, boxed(font, ink, box, 900 if font == "Poppins" else 400, 0.06,
                                 backgroundPaddingX=0.045, content="follow me"), offsetY=0.3)

    for name, font, fill, glow in (
        ("Neon Pink", "Pacifico", "#ffe0f4", "#ff2da0"), ("Neon Cyan", "Pacifico", "#e2fdff", "#00cfff"),
        ("Neon Lime", "Sacramento", "#f0ffe0", "#6dff1f"), ("Neon Violet", "Sacramento", "#efe4ff", "#8b3dff"),
        ("Neon Amber", "Monoton", "#fff3d6", "#ff9d00"), ("Neon Red", "Monoton", "#ffe4e4", "#ff2338"),
        ("Neon Ice", "Poiret One", "#ffffff", "#5aa8ff"), ("Neon Mint", "Poiret One", "#f0fff9", "#17e3a1"),
        ("Neon Diner", "Yellowtail", "#fff0f0", "#ff4d6d"), ("Neon Marquee", "Bungee Inline", "#fff7c2", "#ff7a00"),
    ):
        add("neon", name, neon(font, fill, glow, size=0.1, content="open late"))

    for name, font, fill, edge, width in (
        ("Sticker Pop", "Luckiest Guy", "#ff5a7a", "#ffffff", 0.012),
        ("Sticker Sun", "Luckiest Guy", "#ffc400", "#ffffff", 0.012),
        ("Sticker Sea", "Chewy", "#1aa7ec", "#ffffff", 0.012),
        ("Sticker Leaf", "Chewy", "#2fbf71", "#ffffff", 0.012),
        ("Comic Burst", "Bangers", "#ffef3a", "#d81f26", 0.009),
        ("Comic Ink", "Bangers", "#ffffff", "#111111", 0.01),
        ("Candy Shop", "Sigmar One", "#ff8fc7", "#6a0f49", 0.008),
        ("Gum Drop", "Bubblegum Sans", "#9d7bff", "#ffffff", 0.011),
        ("Jelly", "Modak", "#ff7b39", "#4a1500", 0.006),
        ("Marshmallow", "Modak", "#ffffff", "#ff86b0", 0.008),
        ("Arcade Coin", "Press Start 2P", "#ffd400", "#7a1f00", 0.007),
        ("Player Two", "Press Start 2P", "#59f0ff", "#08245c", 0.007),
    ):
        add("fun", name, outlined(font, fill, edge, width, content="yay!", size=0.07 if "Press" in font else 0.11))

    for name, font, color, extra in (
        ("Headline Condensed", "Bebas Neue", "#ffffff", {"tracking": 0.004}),
        ("Headline Slab", "Alfa Slab One", "#fff6e5", {}),
        ("Headline Heavy", "Archivo Black", "#ffffff", {"textCase": "upper", "lineHeight": 1.0}),
        ("Headline Stadium", "Passion One", "#ffef8a", {"textCase": "upper"}),
        ("Headline Russo", "Russo One", "#f2f6ff", {"textCase": "upper"}),
        ("Headline Fat", "Ultra", "#ffffff", {}),
        ("Headline Bowl", "Bowlby One SC", "#ffe1d6", {}),
        ("Headline Concert", "Concert One", "#d6f6ff", {}),
        ("Headline Paytone", "Paytone One", "#ffffff", {}),
        ("Headline Londrina", "Londrina Solid", "#ffd166", {"textCase": "upper"}),
    ):
        add("headline", name, look(font, 900 if font == "Londrina Solid" else 700 if font == "Passion One" else 400,
                                   0.14, color, content="big news", **extra))

    for name, font, color, extra in (
        ("Magazine", "Abril Fatface", "#fffaf0", {}),
        ("Gallery", "DM Serif Display", "#f4efe6", {"italic": True}),
        ("Cover Story", "DM Serif Display", "#ffffff", {"textCase": "upper", "tracking": 0.006}),
        ("Maison", "Julius Sans One", "#f7f0e3", {"textCase": "upper", "tracking": 0.012}),
        ("Atelier", "Poiret One", "#fff4e8", {"textCase": "upper", "tracking": 0.008}),
        ("Gatsby", "Limelight", "#f5d98b", {}),
        ("Regal", "Cinzel Decorative", "#eeda9c", {}),
        ("Quiet Luxury", "Julius Sans One", "#d8cbb4", {"textCase": "lower", "tracking": 0.02}),
        ("Wedding Script", "Great Vibes", "#fff7f2", {}),
        ("Invitation", "Allura", "#ffe9ee", {}),
        ("Signature", "Sacramento", "#ffffff", {}),
        ("Love Letter", "Satisfy", "#ffd9e0", {}),
    ):
        add("elegant", name, look(font, 700 if font == "Cinzel Decorative" else 400, 0.1, color,
                                  content="evermore", **extra))

    for name, font, color, extra in (
        ("Field Notes", "Patrick Hand", "#fffdf2", {}),
        ("Diary", "Indie Flower", "#fff8e7", {}),
        ("Doodle Note", "Gloria Hallelujah", "#e8f7ff", {}),
        ("Margin Scrawl", "Reenie Beanie", "#ffffff", {"fontSize": 0.13}),
        ("Chalk Talk", "Rock Salt", "#f2f2ea", {"fontSize": 0.065}),
        ("Homework", "Homemade Apple", "#dce8ff", {"fontSize": 0.065}),
        ("Market Stall", "Amatic SC", "#fff1c1", {"fontSize": 0.14, "fontWeight": 700}),
        ("Sunday Brunch", "Courgette", "#ffe3c2", {}),
        ("Postcard Hand", "Kalam", "#fdf6e3", {"fontWeight": 700}),
        ("Bangkok Night", "Sriracha", "#ffcf6e", {}),
        ("Marker Board", "Permanent Marker", "#101418", {"background": "#fbfbf6", "shadow": False}),
        ("Highlighter", "Caveat Brush", "#14120a", {"background": "#f6ff5ae6", "shadow": False}),
    ):
        base = look(font, 400, 0.09, color)
        base.update(extra)
        base["content"] = "note to self"
        add("handwritten", name, base)

    for name, font, fill, edge in (
        ("Seventies Groove", "Shrikhand", "#ffb000", "#6b2a00"),
        ("Disco Fever", "Shrikhand", "#ff5fb0", "#3b0a5c"),
        ("Jukebox", "Righteous", "#ffe8c2", "#b23a1e"),
        ("Roller Rink", "Righteous", "#7ff0e0", "#25306b"),
        ("Old West", "Rye", "#f4d8a0", "#3a1f0c"),
        ("Saloon Sign", "Rye", "#ffffff", "#8c2f1b"),
        ("Cinema Marquee", "Limelight", "#fff1b8", "#7a0d12"),
        ("Carnival", "Fascinate Inline", "#ffd23f", "#b3123e"),
        ("Drive In", "Bungee Shade", "#ff8a5b", "#1d1038"),
        ("Retro Lines", "Monofett", "#ffcf5c", "#2a1200"),
    ):
        add("retro", name, outlined(font, fill, edge, 0.005, content="good times", size=0.11))

    for name, font, color, extra in (
        ("Terminal", "VT323", "#52ff7f", {"background": "#04120aee", "shadow": False, "fontSize": 0.11}),
        ("Boot Screen", "VT323", "#ffb648", {"background": "#160c02ee", "shadow": False, "fontSize": 0.11}),
        ("Pixel Menu", "Silkscreen", "#ffffff", {"background": "#1b1b3aee", "shadow": False}),
        ("Pixel Alert", "Silkscreen", "#ff5470", {"textCase": "upper"}),
        ("Orbit", "Audiowide", "#bfe6ff", {"textCase": "upper", "tracking": 0.006}),
        ("Hyperdrive", "Faster One", "#ffffff", {"fontSize": 0.11}),
        ("Mono Grid", "Major Mono Display", "#d7fff1", {"textCase": "lower"}),
        ("Signal Lost", "Rubik Glitch", "#f0f0ff", {"strokeColor": "#ff005c", "strokeWidth": 0.003}),
        ("Data Code", "Google Sans Code", "#8be9fd", {"background": "#1e1f29", "shadow": False}),
        ("Holo Deck", "Audiowide", "#0b1020", {"background": "#8ef6ff", "shadow": False}),
    ):
        base = look(font, 400, 0.085, color)
        base.update(extra)
        base["content"] = "system online"
        add("tech", name, base)

    for name, font, fill, edge in (
        ("Midnight Horror", "Nosifer", "#d0111b", "#140000"),
        ("Graveyard", "Creepster", "#b8ff4a", "#10240a"),
        ("Witching Hour", "Creepster", "#c58bff", "#14052b"),
        ("Fresh Paint", "Rubik Wet Paint", "#ff4d2e", "#ffffff"),
        ("Drip", "Rubik Wet Paint", "#22d3ee", "#031d24"),
        ("Stencil Ops", "Black Ops One", "#cfd8a8", "#1c2108"),
    ):
        add("spooky", name, outlined(font, fill, edge, 0.004, content="beware", size=0.11))

    for name, title, font, ink, box in (
        ("Lower Third Ink", "Alex Morgan\nProducer", "Inter", "#ffffff", "#0c0f16e6"),
        ("Lower Third Paper", "Alex Morgan\nProducer", "Inter", "#10131a", "#f8f6f0f2"),
        ("Lower Third Royal", "Alex Morgan\nProducer", "Montserrat", "#ffffff", "#2136a8ee"),
        ("Lower Third Ember", "Alex Morgan\nProducer", "Montserrat", "#fff4ec", "#b4421fee"),
        ("Lower Third Sage", "Alex Morgan\nProducer", "Hanken Grotesk", "#f1f7ee", "#3f5e49ee"),
        ("Lower Third Berry", "Alex Morgan\nProducer", "Hanken Grotesk", "#fff0f7", "#8a1f57ee"),
    ):
        base = {**boxed(font, ink, box, 800, 0.006), "fontSize": 0.05, "align": "left"}
        style = keyword(base, title, "Producer", ink, fontWeight=400)
        add("lower-third", name, style, offsetY=0.33)
    return out


def specs(fonts: dict[str, str]) -> list[dict]:
    """The presets that can be made with `fonts` (family -> file name) added
    to the bundled faces."""
    out = []
    for index, (group, name, style, extras) in enumerate(catalogue()):
        family = style["fontFamily"]
        if family not in BUNDLED and family not in fonts:
            continue
        out.append({
            "id": f"{AUTHOR}.{slug(name)}",
            "name": name,
            "group": group,
            "order": 1000 + index,
            "style": style,
            "font": None if family in BUNDLED else fonts[family],
            "offsetY": extras.get("offsetY"),
        })
    return out


def toml_value(value) -> str:
    if isinstance(value, bool):
        return "true" if value else "false"
    if isinstance(value, str):
        return toml_string(value)
    return repr(value)


def preset_toml(spec: dict) -> str:
    lines = [f"id = {toml_string(spec['id'])}", f"name = {toml_string(spec['name'])}", 'language = "Latin"',
             f"order = {spec['order']}"]
    if spec["font"]:
        lines.append(f"font = {toml_string('../../fonts/' + spec['font'])}")
    if spec["offsetY"] is not None:
        lines.append(f"offsetY = {spec['offsetY']}")
    lines += ["", "[style]"]
    style = dict(spec["style"])
    runs = style.pop("runs", [])
    style.setdefault("content", spec["name"])
    lines += [f"{key} = {toml_value(value)}" for key, value in style.items()]
    for run in runs:
        lines += ["", "[[style.runs]]"] + [f"{key} = {toml_value(value)}" for key, value in run.items()]
    return "\n".join(lines) + "\n"


def build(out: Path, fonts: dict[str, str]) -> list[dict]:
    made = []
    for spec in specs(fonts):
        write_text(out / spec["id"] / "preset.toml", preset_toml(spec))
        made.append({"id": spec["id"], "name": spec["name"], "group": spec["group"],
                     "family": spec["style"]["fontFamily"]})
    return made
