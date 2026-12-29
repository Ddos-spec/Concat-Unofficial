#!/usr/bin/env python3
"""Shared by the CipCit CI drivers: the list of checks a run made, the step
summary written from it, and looking at screenshots.

A driver records every check in a `Report`. A failed check does not stop the
run, so one broken dialog still leaves screenshots of everything after it;
`finish` then exits non-zero, so nothing is passed over.
"""
import contextlib
import difflib
import os
import re
import subprocess
import sys
import tempfile
import traceback


class Report:
    def __init__(self, title):
        self.title = title
        self.rows = []
        self.notes = []

    def ok(self, name, detail=""):
        self.rows.append((True, name, detail))
        print(f"ok    {name} {detail}".rstrip(), flush=True)

    def fail(self, name, detail=""):
        self.rows.append((False, name, detail))
        print(f"::error::{self.title}: {name}: {one_line(detail)}", flush=True)

    def check(self, name, condition, detail=""):
        if condition:
            self.ok(name, detail)
        else:
            self.fail(name, detail)
        return bool(condition)

    def note(self, text):
        self.notes.append(text)
        print(text, flush=True)

    @contextlib.contextmanager
    def step(self, name):
        """One thing that must work. An exception fails it and the run goes on."""
        try:
            yield
        except Exception as error:  # noqa: BLE001 - every failure is reported
            traceback.print_exc()
            self.fail(name, f"{type(error).__name__}: {error}")
        else:
            self.ok(name)

    def finish(self):
        failed = sum(1 for passed, _, _ in self.rows if not passed)
        if not self.rows:
            self.fail("any check at all", "the driver ran no check")
            failed = 1
        lines = [f"### {self.title}", "", f"{len(self.rows) - failed} passed, {failed} failed", "",
                 "| result | check | detail |", "| --- | --- | --- |"]
        for passed, name, detail in self.rows:
            lines.append(f"| {'pass' if passed else '**FAIL**'} | {name} | {one_line(detail)[:240]} |")
        if self.notes:
            lines += [""] + [f"- {note}" for note in self.notes]
        summary = os.environ.get("GITHUB_STEP_SUMMARY")
        if summary:
            with open(summary, "a", encoding="utf-8") as out:
                out.write("\n".join(lines) + "\n\n")
        print("\n".join(lines), flush=True)
        return 1 if failed else 0


def one_line(text):
    return " ".join(str(text).split()).replace("|", "\\|")


# ---- screenshots (Pillow, and tesseract where words are looked for) ----

def _image(path, box=None):
    from PIL import Image

    image = Image.open(path).convert("RGB")
    return image.crop(box) if box else image


def colours(path):
    """How many different colours a shrunk copy has: a blank window has few."""
    from PIL import Image

    small = _image(path).resize((320, 200), Image.NEAREST)
    return len(set(small.getdata()))


def changed(before, after, box=None):
    """The share of pixels, 0 to 1, that differ between two screenshots."""
    from PIL import ImageChops

    a, b = _image(before, box), _image(after, box)
    if a.size != b.size:
        return 1.0
    red, green, blue = ImageChops.difference(a, b).split()
    largest = ImageChops.lighter(ImageChops.lighter(red, green), blue)
    difference = largest.point(lambda v: 255 if v > 16 else 0)
    return difference.histogram()[255] / float(a.size[0] * a.size[1])


def colourfulness(path):
    """The mean gap, 0 to 255, between each pixel's strongest and weakest channel."""
    from PIL import ImageChops, ImageStat

    red, green, blue = _image(path).split()
    high = ImageChops.lighter(ImageChops.lighter(red, green), blue)
    low = ImageChops.darker(ImageChops.darker(red, green), blue)
    return ImageStat.Stat(ImageChops.difference(high, low)).mean[0]


def words(path, box=None, scale=3, white=False, invert=True, psm=11):
    """The words tesseract reads in `box`, each with its place in the whole image.

    `white` keeps only near-white pixels, which reads labels set on coloured
    bars (the timeline's clips) where a grey copy does not.
    """
    from PIL import Image, ImageChops, ImageOps, ImageStat

    image = _image(path, box)
    image = image.resize((image.width * scale, image.height * scale), Image.LANCZOS)
    if white:
        red, green, blue = image.split()
        lowest = ImageChops.darker(ImageChops.darker(red, green), blue)
        image = lowest.point(lambda v: 0 if v > 150 else 255)
    else:
        image = image.convert("L")
        if invert and ImageStat.Stat(image).mean[0] < 128:
            image = ImageOps.invert(image)
    left0, top0 = (box[0], box[1]) if box else (0, 0)
    with tempfile.TemporaryDirectory() as folder:
        source = os.path.join(folder, "ocr.png")
        image.save(source)
        tsv = subprocess.run(["tesseract", source, "stdout", "--psm", str(psm), "tsv"],
                             check=True, capture_output=True, text=True, timeout=180).stdout
    found = []
    for line in tsv.splitlines()[1:]:
        cells = line.split("\t")
        if len(cells) < 12 or not cells[11].strip():
            continue
        left, top, width, height = (int(cells[i]) / scale for i in range(6, 10))
        found.append({"text": cells[11].strip(), "x": left0 + left + width / 2,
                      "y": top0 + top + height / 2, "h": height, "right": left0 + left + width})
    return found


def _plain(text):
    return re.sub(r"[^a-z0-9]", "", text.lower())


def _close(a, b):
    if len(b) <= 3:
        return a == b
    return difflib.SequenceMatcher(None, a, b).ratio() >= 0.8


def find_phrase(found, phrase):
    """Where `phrase` stands among `found`: its centre, topmost first, or None."""
    want = [_plain(part) for part in phrase.split()]
    matches = []
    for first in found:
        if not _close(_plain(first["text"]), want[0]):
            continue
        chain = [first]
        for part in want[1:]:
            last = chain[-1]
            after = [w for w in found
                     if abs(w["y"] - last["y"]) < last["h"] and w["x"] > last["x"]
                     and w["x"] - last["right"] < 6 * last["h"] and _close(_plain(w["text"]), part)]
            if not after:
                break
            chain.append(min(after, key=lambda w: w["x"]))
        if len(chain) == len(want):
            matches.append(((chain[0]["x"] + chain[-1]["x"]) / 2, chain[0]["y"]))
    return min(matches, key=lambda m: (m[1], m[0])) if matches else None


def locate(path, box, phrase, scale=3):
    """`find_phrase`, reading the box three ways before giving up.

    One grey copy does not read every label: white text in a dialog over a
    dimmed window and dark text on an accent button each need their own.
    """
    # psm 7 reads a lone button label that sparse-text mode (11) skips.
    for how in ({}, {"white": True}, {"invert": False}, {"psm": 7}):
        place = find_phrase(words(path, box, scale=scale, **how), phrase)
        if place is not None:
            return place
    return None


def run(command, **kwargs):
    kwargs.setdefault("check", True)
    kwargs.setdefault("timeout", 300)
    return subprocess.run(command, **kwargs)


if __name__ == "__main__":
    sys.exit("cipcit_common.py is imported by the other cipcit_*.py drivers")
