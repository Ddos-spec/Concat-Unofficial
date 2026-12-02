import argparse
import os
from pathlib import Path
from PIL import Image, ImageDraw
import numpy as np

REPO_ROOT = Path(__file__).resolve().parent
SRC_LOGO = REPO_ROOT / "assets/icons/concat_logo_512.png"
RES_DIR = REPO_ROOT / "android-native/app/src/main/res"

DENSITIES = {
    "mipmap-mdpi": (48, 108),
    "mipmap-hdpi": (72, 162),
    "mipmap-xhdpi": (96, 216),
    "mipmap-xxhdpi": (144, 324),
    "mipmap-xxxhdpi": (192, 432),
}

# Concat Official Studio Pitch Black Palette
BG_HEX = "#0D0E15"
BG_RGBA = (13, 14, 21, 255)

def extract_tight_white_cat(src_img):
    rgba = src_img.convert("RGBA")
    arr = np.array(rgba, dtype=np.float32)
    r, g, b, a = arr[:, :, 0], arr[:, :, 1], arr[:, :, 2], arr[:, :, 3]
    # Cat is near-white (r~250), blue background is (r~5)
    cat_alpha = np.clip((r - 10.0) / 230.0, 0.0, 1.0) * (a / 255.0)

    cat_y, cat_x = np.where(cat_alpha > 0.05)
    min_x, max_x = cat_x.min(), cat_x.max()
    min_y, max_y = cat_y.min(), cat_y.max()

    cropped_alpha = cat_alpha[min_y : max_y + 1, min_x : max_x + 1]
    h, w = cropped_alpha.shape

    cat_tight = np.zeros((h, w, 4), dtype=np.uint8)
    cat_tight[:, :, 0] = 255
    cat_tight[:, :, 1] = 255
    cat_tight[:, :, 2] = 255
    cat_tight[:, :, 3] = (cropped_alpha * 255.0).astype(np.uint8)
    return Image.fromarray(cat_tight, mode="RGBA")

def make_launcher_badge(cat_img, size, round_shape=False):
    canvas = Image.new("RGBA", (size, size), BG_RGBA)
    target_h = int(size * (0.60 if round_shape else 0.65))
    aspect = cat_img.width / cat_img.height
    target_w = int(target_h * aspect)
    cat_resized = cat_img.resize((target_w, target_h), Image.Resampling.LANCZOS)
    offset_x = (size - target_w) // 2
    offset_y = (size - target_h) // 2
    canvas.paste(cat_resized, (offset_x, offset_y), cat_resized)

    mask = Image.new("L", (size, size), 0)
    draw = ImageDraw.Draw(mask)
    if round_shape:
        draw.ellipse((0, 0, size, size), fill=255)
    else:
        corner_r = int(size * 0.22)
        draw.rounded_rectangle((0, 0, size, size), radius=corner_r, fill=255)

    output = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    output.paste(canvas, (0, 0))
    output.putalpha(mask)
    return output

def main():
    parser = argparse.ArgumentParser(description="Generate Concat Android launcher resources")
    parser.add_argument("--output-dir", type=Path, default=RES_DIR)
    args = parser.parse_args()
    res_dir = args.output_dir
    src = Image.open(SRC_LOGO).convert("RGBA")
    cat = extract_tight_white_cat(src)
    print(f"Extracted tight cat mask: {cat.size}")

    for folder, (launcher_sz, fg_sz) in DENSITIES.items():
        out_dir = os.path.join(res_dir, folder)
        os.makedirs(out_dir, exist_ok=True)

        # 1. ic_launcher.png (official black background squircle)
        launcher_img = make_launcher_badge(cat, launcher_sz, round_shape=False)
        launcher_img.save(os.path.join(out_dir, "ic_launcher.png"), "PNG")

        # 2. ic_launcher_round.png (official black background circle)
        round_img = make_launcher_badge(cat, launcher_sz, round_shape=True)
        round_img.save(os.path.join(out_dir, "ic_launcher_round.png"), "PNG")

        # 3. ic_launcher_foreground.png (for adaptive icon: 108x108 viewport with cat in safe center 60%)
        fg_canvas = Image.new("RGBA", (fg_sz, fg_sz), (0, 0, 0, 0))
        target_h = int(fg_sz * 0.58)
        aspect = cat.width / cat.height
        target_w = int(target_h * aspect)
        cat_resized = cat.resize((target_w, target_h), Image.Resampling.LANCZOS)
        offset_x = (fg_sz - target_w) // 2
        offset_y = (fg_sz - target_h) // 2
        fg_canvas.paste(cat_resized, (offset_x, offset_y), cat_resized)
        fg_canvas.save(os.path.join(out_dir, "ic_launcher_foreground.png"), "PNG")

        print(f"Generated {folder}: {launcher_sz}x{launcher_sz} (badge) and fg {fg_sz}x{fg_sz}")

    # Write adaptive icon XMLs
    anydpi_dir = os.path.join(res_dir, "mipmap-anydpi-v26")
    os.makedirs(anydpi_dir, exist_ok=True)

    # ic_launcher_background.xml
    drawable_dir = os.path.join(res_dir, "drawable")
    os.makedirs(drawable_dir, exist_ok=True)
    with open(os.path.join(drawable_dir, "ic_launcher_background.xml"), "w", encoding="utf-8") as f:
        f.write(f'''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path
        android:fillColor="{BG_HEX}"
        android:pathData="M0,0h108v108h-108z" />
</vector>
''')

    with open(os.path.join(anydpi_dir, "ic_launcher.xml"), "w", encoding="utf-8") as f:
        f.write('''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@mipmap/ic_launcher_foreground" />
</adaptive-icon>
''')

    with open(os.path.join(anydpi_dir, "ic_launcher_round.xml"), "w", encoding="utf-8") as f:
        f.write('''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@mipmap/ic_launcher_foreground" />
</adaptive-icon>
''')

    print("ALL CONCAT OFFICIAL BLACK BACKGROUND ICONS GENERATED SUCCESSFULLY!")

if __name__ == "__main__":
    main()
