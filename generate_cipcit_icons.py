#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-or-later
"""Draws the CipCit icon and writes every raster size the builds need.

The mark is a chick ("cip") whose open beak is a pair of scissors ("cut")
closing on a dashed cut line. The shapes are defined once below, in a
1024 x 1024 space, and used both for the SVG and for the PNGs, so the two
cannot drift apart. Needs Pillow only.

    python generate_cipcit_icons.py                  # everything
    python generate_cipcit_icons.py --android-only   # android-native/ resources
"""

import argparse
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent
ICONS = ROOT / "assets/icons"
NATIVE_RES = ROOT / "android-native/app/src/main/res"
SLINT_RES = ROOT / "src/crates/concat-android/res"

BACKGROUND = "#0D0E15"
YELLOW = "#FFD447"
AMBER = "#FFB52E"
BEAK_TOP = "#FF8A2A"
BEAK_LOW = "#F2661B"
BLUSH = "#FF9466"
MINT = "#5EF2C2"
CREAM = "#FFF3C4"
WHITE = "#FFFFFF"

# A path is a start point followed by cubic segments (control, control, end).
TUFTS = [
    ((318, 316), [((270, 282), (262, 232), (292, 204)), ((336, 226), (366, 262), (372, 296))]),
    ((366, 298), [((362, 244), (388, 198), (434, 186)), ((450, 228), (446, 266), (424, 296))]),
]

UPPER_BLADE = (
    (540, 620),
    [
        ((576, 566), (604, 536), (640, 512)),
        ((732, 450), (830, 372), (936, 272)),
        ((900, 400), (800, 500), (672, 572)),
        ((632, 594), (596, 622), (572, 652)),
        ((552, 668), (524, 642), (540, 620)),
    ],
)


def mirrored(path, axis=560):
    """The path reflected across the horizontal line y = axis."""
    start, segments = path

    def flip(p):
        return (p[0], 2 * axis - p[1])

    return flip(start), [tuple(flip(p) for p in segment) for segment in segments]


LOWER_BLADE = mirrored(UPPER_BLADE)

# (kind, arguments...), painted in order.
SHAPES = [
    *[("path", tuft, AMBER) for tuft in TUFTS],
    ("circle", (392, 548), 262, YELLOW),
    ("ellipse", (362, 652), (62, 40), BLUSH),
    ("circle", (452, 462), 50, BACKGROUND),
    ("circle", (470, 444), 17, WHITE),
    ("path", LOWER_BLADE, BEAK_LOW),
    ("path", UPPER_BLADE, BEAK_TOP),
    ("circle", (622, 560), 32, BACKGROUND),
    ("circle", (622, 560), 13, CREAM),
    ("line", (748, 560), (788, 560), 24, MINT),
    ("line", (830, 560), (870, 560), 24, MINT),
    ("line", (912, 560), (952, 560), 24, MINT),
]

# The middle of the mark's bounding box, which is what gets centred.
MARK_CENTRE = (545, 530)


def place(point, scale):
    """A mark point in the 1024 canvas, scaled about the canvas centre."""
    return tuple(512 + (v - c) * scale for v, c in zip(point, MARK_CENTRE))


def flatten(path, steps=48):
    start, segments = path
    points = [start]
    at = start
    for c1, c2, end in segments:
        for i in range(1, steps + 1):
            t = i / steps
            u = 1 - t
            points.append(
                tuple(
                    u**3 * at[k] + 3 * u**2 * t * c1[k] + 3 * u * t**2 * c2[k] + t**3 * end[k]
                    for k in (0, 1)
                )
            )
        at = end
    return points


def render(size, scale, plate="rounded"):
    """The icon at `size` pixels. `plate` is rounded, round, square or None."""
    big = max(size * 4, 1024)
    k = big / 1024
    image = Image.new("RGBA", (big, big), (0, 0, 0, 0))
    draw = ImageDraw.Draw(image)
    if plate == "rounded":
        draw.rounded_rectangle((0, 0, big - 1, big - 1), radius=big * 0.22, fill=BACKGROUND)
    elif plate == "round":
        draw.ellipse((0, 0, big - 1, big - 1), fill=BACKGROUND)
    elif plate == "square":
        draw.rectangle((0, 0, big, big), fill=BACKGROUND)

    def px(point):
        x, y = place(point, scale)
        return (x * k, y * k)

    def disc(centre, rx, ry, fill):
        x, y = px(centre)
        rx, ry = rx * scale * k, ry * scale * k
        draw.ellipse((x - rx, y - ry, x + rx, y + ry), fill=fill)

    for shape in SHAPES:
        if shape[0] == "path":
            draw.polygon([px(p) for p in flatten(shape[1])], fill=shape[2])
        elif shape[0] == "circle":
            disc(shape[1], shape[2], shape[2], shape[3])
        elif shape[0] == "ellipse":
            disc(shape[1], shape[2][0], shape[2][1], shape[3])
        else:
            _, a, b, width, fill = shape
            draw.line([px(a), px(b)], fill=fill, width=round(width * scale * k))
            for end in (a, b):
                disc(end, width / 2, width / 2, fill)
    return image.resize((size, size), Image.Resampling.LANCZOS)


def svg(scale=0.94):
    def path_data(path):
        start, segments = path
        data = "M%g %g" % start
        for c1, c2, end in segments:
            data += " C%g %g %g %g %g %g" % (*c1, *c2, *end)
        return data + " Z"

    lines = [
        '<?xml version="1.0" encoding="UTF-8"?>',
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1024 1024" width="1024" height="1024">',
        "  <title>CipCit</title>",
        f'  <rect width="1024" height="1024" rx="225" fill="{BACKGROUND}"/>',
        f'  <g transform="translate(512 512) scale({scale}) translate({-MARK_CENTRE[0]} {-MARK_CENTRE[1]})">',
    ]
    for shape in SHAPES:
        if shape[0] == "path":
            lines.append(f'    <path d="{path_data(shape[1])}" fill="{shape[2]}"/>')
        elif shape[0] == "circle":
            (x, y), r, fill = shape[1:]
            lines.append(f'    <circle cx="{x}" cy="{y}" r="{r}" fill="{fill}"/>')
        elif shape[0] == "ellipse":
            (x, y), (rx, ry), fill = shape[1:]
            lines.append(f'    <ellipse cx="{x}" cy="{y}" rx="{rx}" ry="{ry}" fill="{fill}"/>')
        else:
            (x1, y1), (x2, y2), width, fill = shape[1:]
            lines.append(
                f'    <line x1="{x1}" y1="{y1}" x2="{x2}" y2="{y2}" stroke="{fill}" '
                f'stroke-width="{width}" stroke-linecap="round"/>'
            )
    lines += ["  </g>", "</svg>", ""]
    return "\n".join(lines)


# Density folder -> (legacy launcher px, adaptive foreground px).
DENSITIES = {
    "mipmap-mdpi": (48, 108),
    "mipmap-hdpi": (72, 162),
    "mipmap-xhdpi": (96, 216),
    "mipmap-xxhdpi": (144, 324),
    "mipmap-xxxhdpi": (192, 432),
}

# File name under assets/icons/ios -> pixels. ios-app.sh copies them all
# into the bundle and names them in its Info.plist.
IOS = {
    "AppIcon20x20@2x.png": 40,
    "AppIcon20x20@3x.png": 60,
    "AppIcon29x29@2x.png": 58,
    "AppIcon29x29@3x.png": 87,
    "AppIcon40x40@2x.png": 80,
    "AppIcon40x40@3x.png": 120,
    "AppIcon60x60@2x.png": 120,
    "AppIcon60x60@3x.png": 180,
    "AppIcon76x76@2x~ipad.png": 152,
    "AppIcon83.5x83.5@2x~ipad.png": 167,
    "AppIcon1024.png": 1024,
}

VECTOR_BACKGROUND = f"""<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path
        android:fillColor="{BACKGROUND}"
        android:pathData="M0,0h108v108h-108z" />
</vector>
"""

ADAPTIVE_ICON = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@mipmap/ic_launcher_foreground" />
</adaptive-icon>
"""


def save(image, path):
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path, "PNG", optimize=True)


def write_text(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8", newline="\n")


def desktop():
    write_text(ICONS / "cipcit.svg", svg())
    for size in (16, 32, 64, 128, 256, 512, 1024):
        save(render(size, 0.94), ICONS / f"cipcit_logo_{size}.png")
    sizes = (16, 24, 32, 48, 64, 128, 256)
    frames = [render(size, 0.94) for size in sizes]
    frames[-1].save(
        ICONS / "cipcit.ico",
        format="ICO",
        sizes=[(size, size) for size in sizes],
        append_images=frames[:-1],
    )


def ios():
    # iOS rounds the corners itself and takes no transparency.
    for name, size in IOS.items():
        save(render(size, 0.9, plate="square").convert("RGB"), ICONS / "ios" / name)


def android_native(res):
    for folder, (launcher, foreground) in DENSITIES.items():
        save(render(launcher, 0.9), res / folder / "ic_launcher.png")
        save(render(launcher, 0.82, plate="round"), res / folder / "ic_launcher_round.png")
        # Inside the 66dp circle of the 108dp canvas that every mask keeps.
        save(render(foreground, 0.64, plate=None), res / folder / "ic_launcher_foreground.png")
    write_text(res / "drawable/ic_launcher_background.xml", VECTOR_BACKGROUND)
    for name in ("ic_launcher.xml", "ic_launcher_round.xml"):
        write_text(res / "mipmap-anydpi-v26" / name, ADAPTIVE_ICON)


def slint_android():
    for folder, (launcher, _) in DENSITIES.items():
        save(render(launcher, 0.9), SLINT_RES / folder / "ic_launcher.png")


def main():
    parser = argparse.ArgumentParser(description="Generate the CipCit icons")
    parser.add_argument("--android-only", action="store_true", help="only android-native/ resources")
    parser.add_argument("--output-dir", type=Path, default=NATIVE_RES, help="android-native res folder")
    args = parser.parse_args()
    android_native(args.output_dir)
    if not args.android_only:
        desktop()
        ios()
        slint_android()
    print("CipCit icons written")


if __name__ == "__main__":
    main()
