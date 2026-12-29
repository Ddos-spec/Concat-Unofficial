#!/usr/bin/env python3
"""Walks the CipCit window under X and photographs what it shows.

    xvfb-run -a -s "-screen 0 2880x1620x24" \\
        python3 scripts/ci/cipcit_linux_ui.py APP PROJECT OUTDIR

APP is the cipcit binary, PROJECT the folder make-demo-project.py wrote. The
window has no accessibility names on most of its controls, so a control is
found the way a person finds it: its label is read off the screen (tesseract)
and clicked. A label that cannot be read, a click that changes nothing, a
dialog that does not open or close, or a process that is gone, fails the run.

Needs xdotool, ImageMagick's import, tesseract and Pillow.
"""
import os
import subprocess
import sys
import tempfile
import re
import time

from cipcit_common import Report, changed, colours, find_phrase, locate, words

SCREEN = (2880, 1620)
LIBRARY_TABS = ["Media", "Audio", "Text", "Stickers", "Transitions",
                "Effects", "Captions", "Filters", "Adjustments", "Templates"]

report = Report("CipCit on Linux (Xvfb, software GPU)")
app_path, project, out = sys.argv[1:4]
os.makedirs(out, exist_ok=True)


def xdo(*args):
    return subprocess.run(["xdotool", *map(str, args)], check=True, capture_output=True,
                          text=True, timeout=60).stdout


class Window:
    def __init__(self, name, args=(), phone=False):
        self.name = name
        self.log = os.path.join(out, f"{name}.log")
        home = tempfile.mkdtemp(prefix="cipcit-home-")
        env = dict(os.environ, HOME=home,
                   XDG_CONFIG_HOME=os.path.join(home, ".config"),
                   XDG_DATA_HOME=os.path.join(home, ".local", "share"),
                   XDG_CACHE_HOME=os.path.join(home, ".cache"))
        if phone:
            env.update(CIPCIT_PHONE="1", CONCAT_PHONE="1")
        with open(self.log, "wb") as log:
            self.proc = subprocess.Popen([app_path, *args], stdout=log, stderr=subprocess.STDOUT, env=env)
        self.id = self._find()
        if not phone:
            xdo("windowmove", self.id, 0, 0)
            xdo("windowsize", self.id, *SCREEN)
        time.sleep(15)
        report.note(f"{name}: window {self.size[0]}x{self.size[1]}")
        # There is no window manager: keys go where the pointer and focus are.
        subprocess.run(["xdotool", "windowfocus", self.id], check=False, timeout=30)
        g = self._geometry(self.id)
        xdo("mousemove", g["X"] + 3, g["Y"] + g["HEIGHT"] - 3)

    def _find(self):
        deadline = time.time() + 90
        while time.time() < deadline:
            if self.proc.poll() is not None:
                raise RuntimeError(f"the app exited with {self.proc.returncode} before showing a window; see {self.log}")
            result = subprocess.run(["xdotool", "search", "--onlyvisible", "--pid", str(self.proc.pid)],
                                    capture_output=True, text=True, timeout=30)
            ids = result.stdout.split()
            if ids:
                return max(ids, key=lambda i: self._area(i))
            time.sleep(1)
        raise RuntimeError("no window within 90 s")

    def _geometry(self, window_id):
        pairs = dict(line.split("=", 1) for line in
                     xdo("getwindowgeometry", "--shell", window_id).split() if "=" in line)
        return {key: int(pairs[key]) for key in ("X", "Y", "WIDTH", "HEIGHT")}

    def _area(self, window_id):
        geometry = self._geometry(window_id)
        return geometry["WIDTH"] * geometry["HEIGHT"]

    @property
    def size(self):
        geometry = self._geometry(self.id)
        return geometry["WIDTH"], geometry["HEIGHT"]

    def shot(self, label):
        from PIL import Image

        if self.proc.poll() is not None:
            raise RuntimeError(f"the app is gone (exit {self.proc.returncode}) before the {label} screenshot")
        path = os.path.join(out, f"{label}.png")
        subprocess.run(["import", "-window", "root", path], check=True, timeout=60)
        g = self._geometry(self.id)
        image = Image.open(path)
        image.crop((max(g["X"], 0), max(g["Y"], 0),
                    min(g["X"] + g["WIDTH"], image.width), min(g["Y"] + g["HEIGHT"], image.height))).save(path)
        return path

    def click(self, x, y, wait=2.5):
        g = self._geometry(self.id)
        xdo("mousemove", g["X"] + int(x), g["Y"] + int(y))
        time.sleep(0.2)
        xdo("click", 1)
        time.sleep(wait)

    def key(self, chord, wait=2.5):
        xdo("key", "--clearmodifiers", chord)
        time.sleep(wait)

    def close(self):
        alive = self.proc.poll() is None
        report.check(f"{self.name}: the app is still running at the end", alive,
                     "" if alive else f"exit {self.proc.returncode}")
        if alive:
            self.proc.terminate()
            try:
                self.proc.wait(timeout=30)
            except subprocess.TimeoutExpired:
                self.proc.kill()
        with open(self.log, encoding="utf-8", errors="replace") as log:
            panics = [line.strip() for line in log if "panicked at" in line]
        report.check(f"{self.name}: no panic in the log", not panics, panics[0] if panics else "")


def region(window, left, top, right, bottom):
    """A box given in shares of the window."""
    width, height = window.size
    return (int(width * left), int(height * top), int(width * right), int(height * bottom))


def click_label(window, label, box, shot_name, wait=2.5):
    """Reads `label` in `box`, clicks it, and returns (before, after) screenshots."""
    before = window.shot(f"{shot_name}-before")
    place = locate(before, box, label)
    if place is None:
        seen = " ".join(w["text"] for w in words(before, box))
        os.replace(before, os.path.join(out, f"{shot_name}-label-not-found.png"))
        raise RuntimeError(f"the label {label!r} is not on screen; read there: {seen[:200]}")
    window.click(*place, wait=wait)
    return before, window.shot(shot_name)


def library_tabs(window):
    strip = region(window, 0, 0, 0.30, 0.11)
    previous = window.shot("editor")
    report.check("editor with the demo project: not blank", colours(previous) > 40, f"{colours(previous)} colours")
    for number, label in enumerate(LIBRARY_TABS):
        name = f"tab-{number:02d}-{label.lower()}"
        with report.step(f"left panel tab: {label}"):
            place = find_phrase(words(previous, strip), label)
            if place is None:
                read = " ".join(w["text"] for w in words(previous, strip))
                raise RuntimeError(f"tab not found in the strip; read: {read[:200]}")
            window.click(*place)
            current = window.shot(name)
            # Media is the tab the editor opens on.
            if label != "Media" and changed(previous, current) < 0.002:
                raise RuntimeError("clicking the tab changed nothing")
            previous = current
            if label == "Captions":
                window.key("Escape")
                previous = window.shot(f"{name}-closed")
                # A dark card over a dark inspector moves few pixels of the
                # whole window, so only the corner it opens in is compared.
                if changed(current, previous, region(window, 0.75, 0, 1, 0.4)) < 0.01:
                    raise RuntimeError("Escape did not close the captions card")


def inspector(window):
    with report.step("back to the Media tab"):
        now = window.shot("inspector-start")
        place = find_phrase(words(now, region(window, 0, 0, 0.30, 0.11)), "Media")
        if place:
            window.click(*place)
    timeline = region(window, 0, 0.55, 0.78, 1)
    with report.step("zoom the timeline so that clip names are whole"):
        before = window.shot("zoom-before")
        for _ in range(5):
            window.key("ctrl+equal", wait=0.5)
        time.sleep(2)
        after = window.shot("timeline-zoomed")
        if changed(before, after, timeline) < 0.001:
            raise RuntimeError("ctrl+= changed nothing on the timeline")
        os.remove(before)
    tabs_box = region(window, 0.77, 0, 1, 0.2)
    for clip, label, tabs in (("moving", "video clip with a colour effect", ["Video", "Audio", "Effects"]),
                              ("shots", "plain video clip", ["Video", "Audio"]),
                              ("trac", "title clip", ["Text"])):
        with report.step(f"select the {label}"):
            before = window.shot(f"select-{clip}-before")
            matches = [w for w in words(before, timeline, white=True) if clip in w["text"].lower()]
            if not matches:
                raise RuntimeError(f"no clip named like {clip!r} read on the timeline")
            window.click(matches[0]["x"], matches[0]["y"])
            after = window.shot(f"selected-{clip}")
            if changed(before, after, tabs_box) < 0.001 and clip == "moving":
                raise RuntimeError("selecting the clip did not change the inspector")
        for tab in tabs:
            with report.step(f"inspector tab {tab} of the {label}"):
                shot = window.shot(f"inspector-{clip}-{tab.lower()}-before")
                place = find_phrase(words(shot, tabs_box), tab)
                os.remove(shot)
                if place is None:
                    raise RuntimeError("tab not found in the inspector")
                window.click(*place)
                window.shot(f"inspector-{clip}-{tab.lower()}")


def dialog(window, title, chord, expect, prefix):
    with report.step(f"{prefix}{title} dialog opens and closes"):
        width, height = window.size
        before = window.shot(f"{prefix}{title}-before")
        window.key(chord)
        opened = window.shot(f"{prefix}{title}")
        if changed(before, opened) < 0.02:
            raise RuntimeError(f"{chord} opened nothing")
        if locate(opened, (0, 0, width, height), expect, scale=2) is None:
            raise RuntimeError(f"the dialog does not read {expect!r}")
        window.key("Escape")
        closed = window.shot(f"{prefix}{title}-closed")
        if changed(opened, closed) < 0.02:
            raise RuntimeError("Escape did not close it")


def open_tab(window, label):
    shot = window.shot("tabs-strip")
    place = find_phrase(words(shot, region(window, 0, 0, 0.30, 0.11)), label)
    if place is None:
        raise RuntimeError(f"the {label} tab is not in the strip")
    window.click(*place)


def pack_shelves():
    """The asset pack's shelves, and every filter, effect and transition card."""
    # A software adapter leaves the cards undrawn unless asked; drawing them
    # here is also the trial of every shader the pack ships.
    os.environ["CONCAT_REQUIRE_GPU"] = "1"
    try:
        window = Window("pack-session", ["--project", project])
    finally:
        del os.environ["CONCAT_REQUIRE_GPU"]
    for tab in ("Audio", "Stickers"):
        with report.step(f"{tab}: the Library shelf with the asset pack"):
            open_tab(window, tab)
            before, after = click_label(window, "Library", region(window, 0, 0.05, 0.05, 0.30),
                                        f"pack-{tab.lower()}-library", wait=8)
            if changed(before, after) < 0.002:
                raise RuntimeError("opening the Library shelf changed nothing")
    with report.step("every package card draws"):
        time.sleep(420)
        with open(window.log, encoding="utf-8", errors="replace") as log:
            broken = [line.strip() for line in log if re.search(r"WARN .*(cards: |card \S+: |package: )", line)]
        for tab in ("Filters", "Effects", "Transitions"):
            open_tab(window, tab)
            window.shot(f"pack-{tab.lower()}-cards")
        if broken:
            raise RuntimeError(f"{len(broken)} card or package warnings; first: {broken[0][:300]}")
    window.close()


def desktop():
    window = Window("start")
    with report.step("start screen"):
        shot = window.shot("start-screen")
        if colours(shot) <= 20:
            raise RuntimeError("the start screen is blank")
    with report.step("new project sheet"):
        width, height = window.size
        before, after = click_label(window, "New project", (0, 0, width, height), "new-project-sheet")
        if changed(before, after) < 0.01:
            raise RuntimeError("pressing New project opened nothing")
        window.key("Escape")
    window.close()

    window = Window("editor-session", ["--project", project])
    library_tabs(window)
    inspector(window)
    dialog(window, "export", "ctrl+e", "Destination", "")
    dialog(window, "settings", "ctrl+comma", "Settings", "")
    window.close()
    pack_shelves()


def phone():
    window = Window("phone-start", phone=True)
    with report.step("phone layout: start screen"):
        shot = window.shot("phone-start-screen")
        width, _ = window.size
        if width > 700:
            raise RuntimeError(f"the window is {width} wide: not the phone shell")
        if colours(shot) <= 20:
            raise RuntimeError("the start screen is blank")
    window.close()

    window = Window("phone-editor-session", ["--project", project], phone=True)
    with report.step("phone layout: editor"):
        if colours(window.shot("phone-editor")) <= 40:
            raise RuntimeError("the editor is blank")
    for label in ("Media", "Audio", "Text"):
        with report.step(f"phone layout: {label} sheet"):
            bar = region(window, 0, 0.86, 1, 1)
            before, after = click_label(window, label, bar, f"phone-sheet-{label.lower()}")
            if changed(before, after) < 0.02:
                raise RuntimeError("the tool opened no sheet")
            window.key("Escape")
    with report.step("phone layout: export sheet"):
        before, after = click_label(window, "Export", region(window, 0.7762, 0.007, 0.981, 0.048), "phone-export")
        if changed(before, after) < 0.05:
            raise RuntimeError("Export opened nothing")
        window.key("Escape")
    dialog(window, "settings", "ctrl+comma", "Settings", "phone-")
    window.close()


with report.step("cipcit --smoke"):
    home = tempfile.mkdtemp(prefix="cipcit-smoke-")
    smoke = subprocess.run([app_path, "--smoke"], capture_output=True, text=True, timeout=300,
                           env=dict(os.environ, HOME=home))
    with open(os.path.join(out, "smoke.log"), "w", encoding="utf-8") as log:
        log.write(smoke.stdout + smoke.stderr)
    if smoke.returncode != 0:
        raise RuntimeError(f"exit {smoke.returncode}: {(smoke.stdout + smoke.stderr)[-400:]}")

for name, part in (("desktop walk", desktop), ("phone walk", phone)):
    try:
        part()
    except Exception as error:  # noqa: BLE001 - the other walk still runs
        report.fail(name, f"{type(error).__name__}: {error}")

report.note(f"{len([f for f in os.listdir(out) if f.endswith('.png')])} screenshots in the artifact")
sys.exit(report.finish())
