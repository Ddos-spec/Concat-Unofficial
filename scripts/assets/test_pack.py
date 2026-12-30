"""Integrity of the asset pack: the committed manifests, and what the
generators write against what the app's loaders accept.

    python -m unittest discover -s scripts/assets -p "test_*.py"

Needs numpy. Nothing is downloaded and no audio is encoded.
"""

from __future__ import annotations

import json
import re
import sys
import tempfile
import tomllib
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.dont_write_bytecode = True

import build_pack  # noqa: E402
import gen_effects  # noqa: E402
import gen_luts  # noqa: E402
import gen_music  # noqa: E402
import gen_sfx  # noqa: E402
import gen_stickers  # noqa: E402
import gen_text  # noqa: E402
import licences  # noqa: E402
from common import AUTHOR, COMMITTED, REPO, slug  # noqa: E402

CRATES = REPO / "src" / "crates"
PACKAGE_ID = re.compile(rf"^{AUTHOR}\.[a-z0-9-]+$")


def rust_source(*parts: str) -> str:
    return CRATES.joinpath(*parts).read_text(encoding="utf-8")


def struct_fields(source: str, name: str) -> set[str]:
    """The field names of a Rust struct, as the file spells them."""
    body = re.search(rf"struct {name} \{{(.*?)\n\}}", source, re.S).group(1)
    return set(re.findall(r"^    (?:pub )?([a-z_0-9]+):", body, re.M))


def camel(name: str) -> str:
    head, *rest = name.split("_")
    return head + "".join(part.title() for part in rest)


def fetched_fonts() -> dict[str, str]:
    return {entry["family"]: Path(entry["path"]).name
            for entry in build_pack.read_fetch()["files"] if entry["kind"] == "font"}


class CommittedPack(unittest.TestCase):
    def test_every_download_is_pinned_hashed_and_licensed(self):
        manifest = build_pack.read_fetch()
        commits = [source["commit"] for source in manifest["sources"]]
        paths = [entry["path"] for entry in manifest["files"]]
        self.assertEqual(len(paths), len(set(paths)), "a path is listed twice")
        for entry in manifest["files"]:
            with self.subTest(entry["path"]):
                build_pack.check_entry(entry)
                self.assertRegex(entry["sha256"], r"^[0-9a-f]{64}$")
                self.assertGreater(entry["bytes"], 0)
                self.assertTrue(any(f"/{commit}/" in entry["url"] for commit in commits), "not a pinned commit")
                self.assertNotRegex(entry["url"].lower(), r"capcut|bytedance|byteimg|ibyte")

    def test_unsafe_entries_are_refused(self):
        good = build_pack.read_fetch()["files"][0]
        for change in ({"path": "../x.ttf"}, {"path": "C:/x.ttf"}, {"path": "/x.ttf"},
                       {"url": "https://example.com/x.ttf"}, {"license": "CC-BY-NC-4.0"}):
            with self.subTest(change), self.assertRaises(ValueError):
                build_pack.check_entry({**good, **change})

    def test_licence_list_matches_the_manifest(self):
        text = (COMMITTED / "LICENSES.md").read_text(encoding="utf-8")
        self.assertEqual(text, licences.document(), "run scripts/assets/licences.py")
        self.assertTrue((COMMITTED / "CC0-1.0.txt").is_file())

    def test_only_small_text_files_are_committed(self):
        files = [path for path in COMMITTED.rglob("*") if path.is_file()]
        for path in files:
            self.assertIn(path.suffix, {".json", ".md", ".txt"}, path)
        self.assertLess(sum(path.stat().st_size for path in files), 1_000_000)


class Sounds(unittest.TestCase):
    def test_ids_are_unique_and_the_library_is_large(self):
        effects, music = gen_sfx.specs(), gen_music.specs()
        ids = [spec["id"] for spec in effects + music]
        self.assertEqual(len(ids), len(set(ids)))
        self.assertGreaterEqual(len(effects), 300)
        self.assertGreaterEqual(len(music), 40)

    def test_every_category_has_a_shelf_in_the_app(self):
        panel = rust_source("concat", "src", "panes", "sounds.rs")
        table = re.search(r"CATEGORIES[^=]*=\s*\[(.*?)\];", panel, re.S).group(1)
        shelves = set(re.findall(r'"([^"]+)"', table))
        for category in {spec["category"] for spec in gen_sfx.specs() + gen_music.specs()}:
            self.assertIn(category, shelves)

    def test_rendering_is_deterministic(self):
        spec = next(spec for spec in gen_sfx.specs() if spec["category"] == "Click")
        first, second = gen_sfx.render(spec), gen_sfx.render(spec)
        np.testing.assert_array_equal(first, second)
        self.assertTrue(np.isfinite(first).all())


class Packages(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.scratch = tempfile.TemporaryDirectory()
        out = Path(cls.scratch.name)
        cls.luts = gen_luts.build(out)
        cls.others = gen_effects.build(out)
        cls.out = out

    @classmethod
    def tearDownClass(cls):
        cls.scratch.cleanup()

    def test_counts(self):
        self.assertGreaterEqual(len(self.luts), 100)
        kinds = [entry["kind"] for entry in self.others]
        self.assertGreaterEqual(kinds.count("transition"), 60)
        self.assertGreaterEqual(kinds.count("effect"), 80)

    def test_manifests_hold_only_what_the_loader_reads(self):
        rust = rust_source("concat-effects", "src", "manifest.rs")
        tables = {"effect": "Meta", "wgsl": "Wgsl", "transition": "Transition", "lut": "LutTable",
                  "param": "Param"}
        allowed = {table: struct_fields(rust, name) for table, name in tables.items()}
        xfades = set(re.findall(r'"([a-z]+)"', re.search(r"XFADE_NAMES[^=]*= &\[(.*?)\];", rust, re.S).group(1)))
        ids = [entry["id"] for entry in self.luts + self.others]
        self.assertEqual(len(ids), len(set(ids)))
        for ident in ids:
            with self.subTest(ident):
                self.assertRegex(ident, PACKAGE_ID)
                manifest = tomllib.loads((self.out / ident / "effect.toml").read_text(encoding="utf-8"))
                self.assertEqual(manifest["effect"]["id"], ident)
                self.assertTrue(manifest["effect"]["category"])
                for table, value in manifest.items():
                    if table == "format":
                        continue
                    for row in value if isinstance(value, list) else [value]:
                        self.assertLessEqual(set(row), allowed[table] | {"type"}, table)
                if "transition" in manifest:
                    self.assertIn(manifest["transition"]["xfade"], xfades)
                for param in manifest.get("param", []):
                    self.assertLessEqual(param["min"], param["default"])
                    self.assertLessEqual(param["default"], param["max"])
                self.assertTrue((self.out / ident / "effect.wgsl").is_file())

    def test_tables_are_whole(self):
        for entry in self.luts:
            text = (self.out / entry["id"] / "look.cube").read_text(encoding="utf-8")
            rows = [line for line in text.splitlines() if line[:1].isdigit() or line[:1] == "-"]
            self.assertEqual(len(rows), gen_luts.SIZE ** 3, entry["id"])


class Stickers(unittest.TestCase):
    def test_every_sticker_is_a_picture_with_its_own_id(self):
        with tempfile.TemporaryDirectory() as scratch:
            made = gen_stickers.build(Path(scratch))
            self.assertGreaterEqual(len(made), 500)
            ids = [entry["id"] for entry in made]
            self.assertEqual(len(ids), len(set(ids)))
            for entry in made:
                root = ET.parse(Path(scratch) / entry["file"]).getroot()
                self.assertTrue(root.tag.endswith("svg") and len(root), entry["id"])


class TextPresets(unittest.TestCase):
    def test_presets_match_what_the_app_reads(self):
        rust = rust_source("concat", "src", "presets.rs")
        top = {camel(name) for name in struct_fields(rust, "PresetFile")}
        style = {camel(name) for name in struct_fields(rust, "PresetStyle")}
        fonts = fetched_fonts()
        specs = gen_text.specs(fonts)
        self.assertEqual(len(specs), len(gen_text.catalogue()), "a preset names a face the pack lacks")
        ids = [spec["id"] for spec in specs]
        self.assertEqual(len(ids), len(set(ids)))
        for spec in specs:
            with self.subTest(spec["id"]):
                preset = tomllib.loads(gen_text.preset_toml(spec))
                self.assertLessEqual(set(preset), top)
                self.assertLessEqual(set(preset["style"]), style)
                if "font" in preset:
                    self.assertEqual(preset["font"], f"../../fonts/{fonts[preset['style']['fontFamily']]}")


class Android(unittest.TestCase):
    def test_the_app_reads_the_folder_the_build_writes(self):
        kotlin = (REPO / "android-native" / "app" / "src" / "main" / "java" / "uniffi" / "concat_mobile"
                  / "ConcatStudio.kt").read_text(encoding="utf-8")
        gradle = (REPO / "android-native" / "app" / "build.gradle.kts").read_text(encoding="utf-8")
        self.assertIn('PACK = "pack-audio"', kotlin)
        self.assertIn("build/cipcit-pack-assets", gradle)
        self.assertIn('assets / "pack-audio"',
                      (REPO / "scripts" / "assets" / "build_pack.py").read_text(encoding="utf-8"))

    def test_the_apk_gets_every_look_in_the_byte_order_it_reads(self):
        loader = (REPO / "android-native" / "app" / "src" / "main" / "java" / "uniffi" / "concat_mobile"
                  / "PackArt.kt").read_text(encoding="utf-8")
        self.assertIn('FILTERS = "pack-filters"', loader)
        self.assertIn('STICKERS = "pack-stickers"', loader)
        self.assertIn(f"SIZE = {gen_luts.SIZE}", loader)
        with tempfile.TemporaryDirectory() as temporary:
            count = build_pack.android_filters(Path(temporary))
            folder = Path(temporary) / "pack-filters"
            listed = json.loads((folder / "manifest.json").read_text(encoding="utf-8"))["filters"]
            self.assertEqual(count, len(gen_luts.specs()))
            self.assertEqual(len(listed), count)
            for entry in listed:
                self.assertEqual((folder / entry["file"]).stat().st_size, gen_luts.SIZE ** 3 * 3)

    def test_the_apk_gets_every_font_with_its_licence(self):
        from unittest import mock

        loader = (REPO / "android-native" / "app" / "src" / "main" / "java" / "uniffi" / "concat_mobile"
                  / "PackArt.kt").read_text(encoding="utf-8")
        self.assertIn('FONTS = "pack-fonts"', loader)
        fonts = [e for e in build_pack.read_fetch()["files"] if e["kind"] == "font"]
        with tempfile.TemporaryDirectory() as temporary:
            stand_in = Path(temporary) / "stand-in"
            stand_in.write_bytes(b"font")
            with mock.patch.object(build_pack, "fetch", return_value=stand_in):
                count = build_pack.android_fonts(Path(temporary), Path(temporary))
            folder = Path(temporary) / "pack-fonts"
            listed = json.loads((folder / "manifest.json").read_text(encoding="utf-8"))["fonts"]
            self.assertEqual(count, len(fonts))
            self.assertEqual(len({entry["id"] for entry in listed}), count)
            self.assertTrue(all((folder / entry["file"]).is_file() for entry in listed))
            self.assertGreaterEqual(len(list((folder / "licenses").iterdir())), count)

    def test_the_apps_title_templates_name_real_fonts_and_animations(self):
        app = REPO / "android-native" / "app" / "src" / "main" / "java"
        templates = (app / "org" / "standalones" / "concat" / "spike" / "TextTemplates.kt").read_text(encoding="utf-8")
        presets = (app / "uniffi" / "concat_mobile" / "SoftwareText.kt").read_text(encoding="utf-8")
        known = {slug(e["family"]) for e in build_pack.read_fetch()["files"] if e["kind"] == "font"}
        used = set(re.findall(r'"font:([^"]+)"', templates))
        self.assertTrue(used)
        self.assertEqual(used - known, set())
        kinetic = re.search(r"enum class KineticPreset \{(.*?)\}", presets, re.S).group(1)
        moves = set(re.findall(r'animation = "([A-Z]+)"', templates))
        self.assertEqual(moves - set(re.findall(r"[A-Z]+", kinetic)), set())


if __name__ == "__main__":
    unittest.main()
