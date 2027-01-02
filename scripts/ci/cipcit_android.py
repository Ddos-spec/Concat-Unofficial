#!/usr/bin/env python3
"""Drives the CipCit Android app on an emulator with adb and uiautomator.

    python3 scripts/ci/cipcit_android.py APK OUTDIR

Home, a new project on a clip ffmpeg makes here, every tool of the editor's
bottom toolbar, then an export; the exported MP4 is pulled and checked with
ffprobe. After that the editing tools one by one, checked against the draft the
app autosaves and the pixels of the preview. OUTDIR gets the screenshots, a screen recording, logcat and the MP4.
The labels are the app's own Indonesian ones. Needs adb, aapt2, ffmpeg,
ffprobe and Pillow, and one booted device.
"""
import functools
import glob
import itertools
import json
import os
import re
import subprocess
import sys
import threading
import time
import xml.etree.ElementTree as ET

from cipcit_common import Report, colours, run

PACKAGE = "app.cipcit.editor"
CLIP = "cipcit-clip.mp4"
CLIP_SECONDS = 8
# The bottom toolbar lies below this share of the screen; the timeline's bars, some of which
# carry the same words ("Gambar", a title's text), lie above it.
BAR = 0.88
# Items only the root toolbar has: seeing one without the root's first items means it is slid.
ROOT_ONLY = ("Penanda", "Overlay", "Rasio aspek", "Latar", "Rekam video", "Rekam layar", "Gambar", "Bin media",
             "Panduan", "Panduan aktif", "Panduan penggaris", "Skop warna", "Tutup skop", "Lapisan warna")

report = Report("CipCit on an Android emulator")
STUCK = itertools.count(1)
apk, out = sys.argv[1], sys.argv[2]
os.makedirs(out, exist_ok=True)


def adb(*args, timeout=120, check=True):
    return subprocess.run(["adb", *args], check=check, capture_output=True, text=True,
                          errors="replace", timeout=timeout).stdout


def shell(command, timeout=120, check=True):
    return adb("shell", command, timeout=timeout, check=check)


def plain(text):
    return " ".join(text.split())


class Node:
    def __init__(self, element):
        self.text = plain(element.get("text", ""))
        self.desc = plain(element.get("content-desc", ""))
        self.rid = element.get("resource-id", "")
        self.package = element.get("package", "")
        self.clickable = element.get("clickable") == "true"
        left, top, right, bottom = map(int, re.findall(r"-?\d+", element.get("bounds", "[0,0][0,0]")))
        self.width, self.height = right - left, bottom - top
        self.x, self.y = (left + right) // 2, (top + bottom) // 2


def dump():
    """The window on screen as uiautomator sees it, system dialogs answered."""
    for _ in range(8):
        shell("rm -f /sdcard/cipcit-ui.xml; uiautomator dump /sdcard/cipcit-ui.xml", check=False)
        xml = adb("exec-out", "cat", "/sdcard/cipcit-ui.xml", check=False)
        if "<hierarchy" not in xml:
            time.sleep(2)
            continue
        nodes = [Node(element) for element in ET.fromstring(xml[xml.index("<hierarchy"):]).iter("node")]
        stuck = next((n for n in nodes if "isn't responding" in n.text), None)
        if stuck:
            if "CipCit" in stuck.text or PACKAGE in stuck.text:
                report.fail("the app is not responding", stuck.text)
            wait = next((n for n in nodes if n.text == "Wait"), None)
            if wait:
                tap(wait, 2)
                continue
        if any("permissioncontroller" in n.package for n in nodes):
            allow = next((n for n in nodes if n.text in ("Allow", "While using the app", "Allow all")), None)
            if allow:
                tap(allow, 1.5)
                continue
        return nodes
    raise RuntimeError("uiautomator gave no window dump")


@functools.lru_cache(maxsize=None)  # the device is not turned during a run
def screen_size():
    width, height = map(int, re.findall(r"(\d+)x(\d+)", shell("wm size"))[-1])
    return width, height


def tap(node, wait=1.5):
    shell(f"input tap {node.x} {node.y}")
    time.sleep(wait)


def find(nodes, label, contains=False, lowest=None, highest=None):
    """The node reading `label`; lowest/highest are bounds in shares of the height."""
    height = screen_size()[1]
    label = label if contains else plain(label)  # a node's text has its line breaks folded
    for node in nodes:
        matched = label in (node.text, node.desc) if not contains else label in node.text or label in node.desc
        if matched and (lowest is None or node.y >= height * lowest) \
                and (highest is None or node.y <= height * highest):
            return node
    return None


def wait_for(label, seconds=60, **kwargs):
    deadline = time.time() + seconds
    while True:
        nodes = dump()
        node = find(nodes, label, **kwargs)
        if node:
            return node
        if time.time() > deadline:
            seen = sorted({n.text for n in nodes if n.text})
            raise RuntimeError(f"{label!r} did not appear in {seconds} s; on screen: {', '.join(seen)[:300]}")
        time.sleep(1.5)


def screenshot(name):
    path = os.path.join(out, f"{name}.png")
    with open(path, "wb") as handle:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], check=True, stdout=handle, timeout=60)
    return path


class Recorder:
    """screenrecord stops at three minutes, so it is started again and again."""

    def __init__(self):
        self.stop = False
        self.count = 0
        self.thread = threading.Thread(target=self._loop, daemon=True)

    def _loop(self):
        while not self.stop and self.count < 10:
            self.count += 1
            started = time.time()
            shell(f"screenrecord --size 720x1600 --bit-rate 2000000 --time-limit 180 "
                  f"/data/local/tmp/cipcit-screen-{self.count}.mp4", timeout=240, check=False)
            if time.time() - started < 3:
                break

    def finish(self):
        self.stop = True
        shell("pkill -2 screenrecord", check=False)
        self.thread.join(timeout=30)
        time.sleep(3)
        pulled = 0
        for number in range(1, self.count + 1):
            target = os.path.join(out, f"screen-{number}.mp4")
            adb("pull", f"/data/local/tmp/cipcit-screen-{number}.mp4", target, check=False)
            pulled += os.path.isfile(target) and os.path.getsize(target) > 0
        report.note(f"screen recording: {pulled} file(s)" if pulled else
                    "no screen recording: the emulator's screenrecord gave none")


def package_of(path):
    tools = sorted(glob.glob(os.path.join(os.environ["ANDROID_HOME"], "build-tools", "*", "aapt2")))
    badging = run([tools[-1], "dump", "badging", path], capture_output=True, text=True).stdout
    return re.search(r"package: name='([^']+)'", badging).group(1)


def launcher(package):
    lines = shell(f"cmd package resolve-activity --brief -c android.intent.category.LAUNCHER {package}")
    return lines.strip().splitlines()[-1]


def make_clip():
    path = os.path.join(out, CLIP)
    run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", f"testsrc2=s=1280x720:r=30:d={CLIP_SECONDS}",
         "-f", "lavfi", "-i", f"sine=frequency=440:duration={CLIP_SECONDS}",
         "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", path])
    shell("mkdir -p /sdcard/DCIM/Camera")
    adb("push", path, f"/sdcard/DCIM/Camera/{CLIP}")
    for _ in range(20):
        shell("content call --uri content://media/ --method scan_volume --arg external_primary", check=False)
        if CLIP in shell("content query --uri content://media/external/video/media --projection _display_name",
                         check=False):
            return path
        time.sleep(3)
    raise RuntimeError("the clip never appeared in the media store")


def editor_is_up(nodes):
    return bool(find(nodes, "Ekspor")) and all(find(nodes, label, lowest=0.7) for label in ("Teks", "Stiker"))


def wait_for_editor(seconds):
    deadline = time.time() + seconds
    while time.time() < deadline:
        if editor_is_up(dump()):
            return True
        time.sleep(2)
    return False


def picker_items():
    """The media tiles of Android's photo picker, once it is open, top left first."""
    deadline = time.time() + 40
    while True:
        nodes = dump()
        picker = [n for n in nodes if "photopicker" in n.package or "providers.media" in n.package
                  or "documentsui" in n.package]
        if picker:
            break
        if time.time() > deadline:
            raise RuntimeError("no system picker opened")
        time.sleep(2)
    width, height = screen_size()
    thumbs = [n for n in picker if re.search(r"^(Video|Media) |taken on|" + re.escape(CLIP), n.desc + " " + n.text)
              or n.rid.endswith("icon_thumbnail")]
    thumbs = [n for n in thumbs if n.width < width * 0.6] or thumbs  # not the grid around them
    if not thumbs:
        thumbs = [n for n in picker if n.clickable and n.y > height * 0.15
                  and width / 5 < n.width < width / 2 and 0.8 < n.height / max(n.width, 1) < 1.25]
    if not thumbs:
        raise RuntimeError("no video thumbnail in the picker")
    # A tile and the picture inside it can both match; tapping one place twice unpicks it.
    tiles = []
    for node in sorted(thumbs, key=lambda n: (n.y, n.x)):
        if all(abs(node.x - tile.x) > width / 10 or abs(node.y - tile.y) > width / 10 for tile in tiles):
            tiles.append(node)
    return tiles


def confirm_picker():
    """Presses the picker's Add button, where it has one; says whether it did."""
    height = screen_size()[1]
    for node in dump():
        if (node.text.startswith(("Add", "Done")) or node.desc in ("Add", "Done")) and node.y > height * 0.7:
            tap(node, 3)
            return True
    return False


def pick_clip():
    """Chooses the only video in Android's photo picker."""
    items = picker_items()
    screenshot("02-photo-picker")
    tap(items[0], 3)
    confirm_picker()


def open_project(component, package):
    tap(wait_for("Video baru"), 3)
    with report.step("new project: the clip chosen in the system photo picker"):
        pick_clip()
        if not wait_for_editor(90):
            raise RuntimeError("the editor did not open after picking the clip")
        # A truncated copy shows up as a preview error; record what was copied.
        time.sleep(3)
        report.note("app copy of the clip: " + shell(f"run-as {package} ls -l files/media", check=False).strip())
        if find(dump(), "Media3 preview error", contains=True):
            report.note("the preview reports a Media3 error after import")
        return
    # The picker differs between system images. The app's own `import` extra
    # opens the same editor, so the rest is still exercised; the failure above
    # stays on the report.
    report.note("opening the clip through the app's `import` launch extra instead of the picker")
    shell("am force-stop com.google.android.providers.media.module", check=False)
    adb("push", os.path.join(out, CLIP), f"/data/local/tmp/{CLIP}")
    shell(f"chmod 644 /data/local/tmp/{CLIP}")
    shell(f"run-as {package} sh -c 'mkdir -p files && cp /data/local/tmp/{CLIP} files/{CLIP}'")
    shell(f"am force-stop {package}")
    shell(f"am start -W -n {component} --es import /data/user/0/{package}/files/{CLIP}")
    if not wait_for_editor(90):
        raise RuntimeError("the editor did not open through the import extra either")


def slide_to(label, y, lowest=None):
    """Slides the sideways row at height y, to its end and back, until `label` is whole enough
    on screen to tap; None if the row has no such item."""
    width, height = screen_size()

    def look(nodes):
        node = find(nodes, label, lowest=lowest)
        # A label half off the edge takes the tap badly.
        return node if node and width * 0.04 < node.x < width * 0.96 else None

    node = look(dump())
    if node:
        return node
    for start, end in ((0.75, 0.35), (0.35, 0.75)):
        seen = None
        for _ in range(25):
            shell(f"input swipe {int(width * start)} {y} {int(width * end)} {y} 500")
            time.sleep(1)
            nodes = dump()
            node = look(nodes)
            if node:
                return node
            now = sorted((n.text, n.x) for n in nodes if n.text and abs(n.y - y) < height * 0.04)
            if now == seen:  # the row stopped moving: this is its end
                break
            seen = now
    return None


def toolbar_item(label, anchor="Teks"):
    """Finds a bottom toolbar item, sliding the toolbar for it. `anchor` is an item that toolbar
    shows before it is slid, and gives the height to slide at."""
    height = screen_size()[1]
    known = find(dump(), anchor, lowest=BAR)
    node = slide_to(label, known.y if known else int(height * 0.93), lowest=BAR)
    if not node:
        raise RuntimeError(f"no {label!r} in the bottom toolbar")
    return node


def in_row(label, anchor):
    """A pill of a panel's sideways row; `anchor` is a pill of that row already on screen."""
    node = slide_to(label, wait_for(anchor, seconds=20).y)
    if not node:
        raise RuntimeError(f"no {label!r} in the row of {anchor!r}")
    return node


def rewind_toolbar(nodes):
    """The root toolbar left slid to its far end hides what editor_is_up looks for."""
    width, _ = screen_size()
    item = next((n for label in ROOT_ONLY for n in [find(nodes, label, lowest=BAR)] if n), None)
    # A panel's title can carry the same word ("Latar", "Overlay"); a panel has a ✓ or a ‹.
    if not item or not find(nodes, "Ekspor") or find(nodes, "✓") or find(nodes, "‹"):
        return False
    for _ in range(15):
        shell(f"input swipe {int(width * 0.3)} {item.y} {int(width * 0.8)} {item.y} 300")
        time.sleep(1)
        if editor_is_up(dump()):
            return True
    return False


def reopen():
    """The way out when no panel's close leads back: the app is restarted and the project opened
    from the home screen, so that one stuck step does not take the following ones with it."""
    name = draft().get("name")
    if not name:
        raise RuntimeError("could not get back to the editor's root toolbar, and no draft to reopen")
    screenshot(f"stuck-{next(STUCK):02d}")
    shell(f"am force-stop {PACKAGE}")
    shell(f"am start -W -n {launcher(PACKAGE)}", timeout=180)
    tap(wait_for(name, seconds=60, contains=True), 3)
    if not wait_for_editor(90):
        raise RuntimeError("could not get back to the editor's root toolbar, even after a restart")
    report.note("the app was restarted to get back to the editor (see stuck-*.png)")


def back_to_root():
    for _ in range(8):
        nodes = dump()
        if editor_is_up(nodes) or rewind_toolbar(nodes):
            return
        if find(nodes, "Video baru"):
            break
        # "✕" in the top bar closes the editor itself, so only a panel's counts.
        close = find(nodes, "Batal") or find(nodes, "‹", lowest=0.5) \
            or find(nodes, "✓", lowest=0.4) or find(nodes, "✕", lowest=0.4)
        if close:
            tap(close, 2)
        else:
            shell("input keyevent 4")
            time.sleep(2)
    reopen()


PANELS = [
    # toolbar label, file name, what the opened panel shows (any of these)
    ("Edit", "edit", ["Bagi"]),
    ("Audio", "audio", ["Suara"]),
    ("Teks", "text", ["Tambahkan teks"]),
    ("Stiker", "sticker", ["Posisi horizontal", "Batal"]),
    ("Efek", "effect", ["Efek Video GPU"]),
    ("Transisi", "transition", ["Tambahkan dua klip", "Larut silang"]),
    ("Filter", "filter", ["Filter Video"]),
    ("Sesuaikan", "adjust", ["Sesuaikan"]),
    ("Rasio aspek", "aspect", ["Rasio Kanvas"]),
]


def panels():
    for number, (label, name, markers) in enumerate(PANELS, start=4):
        with report.step(f"bottom toolbar: {label}"):
            back_to_root()
            tap(toolbar_item(label), 3)
            nodes = dump()
            screenshot(f"{number:02d}-panel-{name}")
            if not any(find(nodes, marker, contains=True) for marker in markers):
                seen = sorted({n.text for n in nodes if n.text})
                raise RuntimeError(f"none of {markers} on screen: {', '.join(seen)[:300]}")
            if label == "Sesuaikan" and editor_is_up(nodes):
                raise RuntimeError("the adjust panel did not replace the toolbar")


def red_bar(path, box=None):
    """The mean red of the pixels reading as the test card's red bar, and their share.
    A pack look pulls that red down; a layout shift cannot."""
    from PIL import Image

    picture = Image.open(path).convert("RGB")
    picture = (picture.crop(box) if box else picture).resize((270, 270), Image.NEAREST)
    reds = [r for r, g, b in picture.getdata() if r > 150 and g < 60 and b < 60]
    return (sum(reds) / len(reds) if reds else 0.0), len(reds) / (270 * 270)


def pack_art():
    """The asset pack's looks and stickers are in the APK and reach the picture."""
    width, height = screen_size()
    preview = (0, int(height * 0.12), width, int(height * 0.54))
    with report.step("a filter from the asset pack changes the preview"):
        back_to_root()
        tap(toolbar_item("Filter"), 3)
        tap(wait_for("Cinematic", seconds=20, lowest=0.5), 3)
        dump()  # answers any system dialog before the pictures are compared
        before = screenshot("12b-pack-filter-off")
        tap(wait_for("Harbor Teal", seconds=20, lowest=0.6), 6)
        after = screenshot("12c-pack-filter-on")
        (plain, seen), (graded, kept) = red_bar(before, preview), red_bar(after, preview)
        report.check("the preview's red bar takes the look",
                     plain > 245 and seen > 0.03 and kept > 0.03 and graded < plain - 12,
                     f"red {plain:.0f} to {graded:.0f}")
        kinds = colours(after)
        report.check("the graded preview is not blank", kinds > 100, f"{kinds} colours")
    with report.step("a sticker from the asset pack"):
        with open(os.path.join(os.path.dirname(__file__), "..", "..", "assets", "cipcit-pack", "fetch.json"),
                  encoding="utf-8") as handle:
            first = next(e["name"] for e in json.load(handle)["files"]
                         if e["kind"] == "emoji" and e["path"].endswith(".png"))
        back_to_root()
        tap(toolbar_item("Stiker"), 3)
        tap(wait_for(first, seconds=30), 2)
        screenshot("12d-pack-sticker-picked")
        tap(wait_for("Tambahkan", seconds=15), 4)
        screenshot("12e-pack-sticker-added")
        if not wait_for_editor(30):
            raise RuntimeError("the editor did not come back after adding the sticker")


def open_library(package):
    """A sound found online lands on the timeline, on the device's own connection."""
    with report.step("a sound from the open library"):
        back_to_root()
        tap(toolbar_item("Audio"), 3)
        tap(wait_for("Online", seconds=20, lowest=0.6), 3)
        tap(wait_for("Efek suara", seconds=20), 2)
        tap(wait_for("Cari", seconds=10), 3)
        screenshot("15-library-results")
        tap(wait_for("Pakai", seconds=60), 8)
        deadline = time.time() + 90
        while time.time() < deadline and find(dump(), "Pustaka online"):
            time.sleep(3)
        screenshot("16-library-added")
        saved = shell(f"run-as {package} ls files/online-audio", check=False)
        report.check("the sound was downloaded with its credit", ".credit" in saved, saved.strip()[:200])


def exported_files(package):
    listing = shell(f"find /sdcard/Movies /sdcard/Android/data/{package}/files -name '*.mp4' "
                    f"-exec stat -c '%s %n' {{}} + 2>/dev/null", check=False)
    found = {}
    for line in listing.splitlines():
        size, _, path = line.strip().partition(" ")
        if size.isdigit() and not os.path.basename(path).startswith("."):
            found[path] = int(size)
    return found


def gallery_export(package):
    """Presses the export sheet's button and waits for the finished file or files."""
    before = exported_files(package)
    button = wait_for("Ekspor ke Galeri", contains=True)
    tap(button, 1)
    started, last = time.time(), {}
    while True:
        new = {path: size for path, size in exported_files(package).items() if path not in before}
        busy = find(dump(), "Mengekspor", contains=True) is not None
        if new and not busy and new == last and all(new.values()):
            break
        last = new
        if time.time() - started > 900:
            raise RuntimeError("no exported file after 900 s")
        if not busy and not new and time.time() - started > 90:
            screenshot("14-export-failed")
            raise RuntimeError("the export stopped without writing a video")
        time.sleep(5)
    return new


def export(package):
    back_to_root()
    tap(wait_for("Ekspor", highest=0.2), 2)
    button = wait_for("Ekspor ke Galeri", contains=True)
    for choice in ("720P", "maks 30fps"):
        tap(wait_for(choice, seconds=15), 1)
    screenshot("13-export-sheet")
    new = gallery_export(package)
    screenshot("14-export-done")
    offered = any(find(dump(), "Lanjut di CapCut") for _ in range(3))
    report.check("a finished export offers to go on in CapCut", offered, "")
    if offered:
        tap(wait_for("Selesai", seconds=10), 2)
    path = max(new, key=new.get)
    report.check("the export lands in the gallery (Movies/)", path.startswith(("/sdcard/Movies/", "/storage/emulated/0/Movies/")),
                 path)
    local = os.path.join(out, "cipcit-export.mp4")
    adb("pull", path, local, timeout=600)
    facts = json.loads(run(["ffprobe", "-v", "error", "-show_entries",
                            "stream=codec_type,codec_name,width,height:format=duration,size", "-of", "json", local],
                           capture_output=True, text=True).stdout)
    streams = {s["codec_type"]: s for s in facts["streams"]}
    picture = streams.get("video", {})
    duration = float(facts["format"]["duration"])
    report.check("ffprobe: a video stream, 720 on its short side",
                 min(picture.get("width", 0), picture.get("height", 0)) == 720, json.dumps(picture))
    report.check("ffprobe: an audio stream", "audio" in streams, streams.get("audio", {}).get("codec_name", "none"))
    report.check(f"ffprobe: about {CLIP_SECONDS} s long", abs(duration - CLIP_SECONDS) < 1,
                 f"{duration:.2f} s, {facts['format']['size']} bytes")
    frame = os.path.join(out, "export-frame.png")
    run(["ffmpeg", "-v", "error", "-y", "-ss", "2", "-i", local, "-frames:v", "1", frame])
    report.check("the exported picture is not blank", colours(frame) > 20, f"{colours(frame)} colours")
    red, share = red_bar(frame)
    report.check("the exported picture carries the pack look", share > 0.03 and red < 243, f"red {red:.0f}")


def draft():
    """The project the editor has open, as the app's autosave wrote it."""
    current = shell(f"run-as {PACKAGE} cat files/drafts/current", check=False).strip()
    named = re.fullmatch(r"[A-Za-z0-9_-]+", current) and current != "last"
    path = f"files/drafts/{current}.json" if named else "files/last_draft.json"
    text = shell(f"run-as {PACKAGE} cat {path}", check=False)
    return json.loads(text) if text.lstrip().startswith("{") else {}


def wait_draft(wanted, seconds=20):
    """Polls the autosave until `wanted` holds; returns the draft, or None."""
    deadline = time.time() + seconds
    while True:
        try:
            doc = draft()
            if wanted(doc):
                return doc
        except (ValueError, KeyError, IndexError):  # read while being replaced, or not there yet
            pass
        if time.time() > deadline:
            return None
        time.sleep(1.5)


def main_clip(doc):
    return next(c for c in doc["clips"] if c["lane"] == 0)


def saved(name, wanted, seconds=20):
    report.check(name, wait_draft(wanted, seconds) is not None, "")


def clip_tool(label):
    back_to_root()
    tap(toolbar_item("Edit"), 2)
    tap(toolbar_item(label, anchor="Bagi"), 2)


def root_tool(label):
    back_to_root()
    tap(toolbar_item(label), 2.5)


def preview_red():
    """The share of the preview that still reads as the test card's red bar."""
    width, height = screen_size()
    return red_bar(screenshot("preview"), (0, int(height * 0.12), width, int(height * 0.54)))[1]


def preview_dark():
    """The share of the preview that is as good as black."""
    from PIL import Image

    width, height = screen_size()
    picture = Image.open(screenshot("preview")).convert("RGB")
    picture = picture.crop((0, int(height * 0.12), width, int(height * 0.54))).resize((270, 270), Image.NEAREST)
    return sum(1 for r, g, b in picture.getdata() if r < 24 and g < 24 and b < 24) / (270 * 270)


def settled(read, done, seconds=40):
    """Reads the preview until it shows what it should: a slow device rebuilds its player first."""
    deadline = time.time() + seconds
    while True:
        value = read()
        if done(value) or time.time() > deadline:
            return value
        time.sleep(2)


def video_row():
    """The height of the main track on screen."""
    _, height = screen_size()
    nodes = dump()
    handle = find(nodes, "Pangkas awal klip")
    # With no clip selected, the video row sits a little under the transport row and its "Magnet".
    transport = find(nodes, "Magnet")
    return handle.y if handle else transport.y + int(height * 0.08) if transport else int(height * 0.75)


def scrub(share):
    """Slides the timeline: a positive share of the width moves the playhead later."""
    width, _ = screen_size()
    y = video_row()
    start = 0.85 if share > 0 else 0.15
    shell(f"input swipe {int(width * start)} {y} {int(width * (start - share))} {y} 600")
    time.sleep(2)


def made_files():
    listing = shell(f"find /sdcard/Pictures/CipCit /sdcard/Music/CipCit /sdcard/Android/data/{PACKAGE}/files "
                    f"-type f \\( -name '*.png' -o -name '*.gif' -o -name '*.m4a' \\) 2>/dev/null", check=False)
    # A file still being written to the gallery is hidden under a ".pending" name.
    return {line.strip() for line in listing.splitlines()
            if line.strip() and not os.path.basename(line.strip()).startswith(".")}


def export_other(label, suffix, kind):
    """One of the export sheet's other outputs, pulled and read back with ffprobe."""
    back_to_root()
    before = made_files()
    tap(wait_for("Ekspor", highest=0.2), 2)
    tap(wait_for(label, seconds=20), 2)
    deadline = time.time() + 600
    while True:
        new = [p for p in made_files() - before if p.endswith(suffix)]
        if new and not find(dump(), "Mengekspor", contains=True):
            break
        if time.time() > deadline:
            screenshot("export-other-failed")
            raise RuntimeError(f"no {suffix} file after {label!r}")
        time.sleep(3)
    local = os.path.join(out, "other" + suffix)
    adb("pull", new[0], local, timeout=300)
    facts = json.loads(run(["ffprobe", "-v", "error", "-show_entries", "stream=codec_type,codec_name,width,height",
                            "-of", "json", local], capture_output=True, text=True).stdout)
    stream = next((s for s in facts.get("streams", []) if s.get("codec_type") == kind), None)
    report.check(f"ffprobe: {label} holds a {kind} stream", stream is not None, json.dumps(stream))


def restore(key, undo):
    """Takes off what a step that failed halfway left on the clip, so later steps see the picture."""
    try:
        if main_clip(draft()).get(key):
            undo()
    except Exception as error:  # noqa: BLE001 - the step's own failure is what gets reported
        report.note(f"could not undo {key!r}: {error}")


def features(package, component):
    """Editing tools beyond the first round, each proven by what the autosave holds or by the pixels.
    Every step starts from the root toolbar and undoes what would disturb the next."""
    with report.step("the project is autosaved"):
        saved("the draft holds the clip", lambda d: len(d["clips"]) >= 1)

    with report.step("a clip can be deactivated and brought back"):
        try:
            clip_tool("Nonaktifkan")
            saved("the deactivated clip is saved as off", lambda d: main_clip(d)["off"])
            screenshot("20-deactivated")
            tap(toolbar_item("Aktifkan", anchor="Bagi"), 2)
            saved("the clip is active again", lambda d: not main_clip(d)["off"])
        finally:
            restore("off", lambda: clip_tool("Aktifkan"))

    with report.step("colour curves"):
        clip_tool("Kurva & HSL")
        graph = wait_for("Grafik kurva", seconds=15)
        shell(f"input swipe {graph.x} {graph.y} {graph.x} {graph.y - graph.height // 3} 500")
        saved("dragging the curve grades the clip", lambda d: main_clip(d)["curves"] != "")
        screenshot("21-curves")
        tap(wait_for("Reset warna"), 2)
        saved("reset clears the curve", lambda d: main_clip(d)["curves"] == "")

    with report.step("a keyframe"):
        clip_tool("Keyframe")
        tap(wait_for("Tambah keyframe", seconds=15), 2)
        keys = ("motionX", "motionY", "motionScale", "motionRotation", "motionOpacity", "motionVolume")
        saved("the keyframe is saved", lambda d: any(main_clip(d)[k] for k in keys))
        screenshot("22-keyframe")
        tap(in_row("Hapus semua", "Hapus keyframe"), 2)
        saved("keyframes are removed", lambda d: not any(main_clip(d)[k] for k in keys))

    with report.step("cropping the picture"):
        clip_tool("Potong bingkai")
        tap(wait_for("1:1", seconds=15), 2)
        saved("the crop is saved", lambda d: main_clip(d)["crop"] != "")
        screenshot("23-crop")
        tap(wait_for("Asli", seconds=15), 2)
        saved("the crop is undone", lambda d: main_clip(d)["crop"] == "")

    with report.step("the canvas background"):
        root_tool("Latar")
        tap(wait_for("Buram sedang", seconds=15), 2)
        saved("the blurred background is saved", lambda d: main_clip(d)["background"] == "blur:2")
        screenshot("24-background")
        tap(wait_for("Isi penuh", seconds=15), 2)

    with report.step("a video effect"):
        root_tool("Efek")
        tap(wait_for("Efek Halo Blur", seconds=15), 3)
        saved("the effect is on the project", lambda d: len(d["effects"]) == 1)
        screenshot("25-effect")
        tap(wait_for("Efek Halo Blur", seconds=15), 3)
        saved("the effect comes off", lambda d: not d["effects"])

    with report.step("an adjustment layer greys the picture under it"):
        # The clip's own filter would win over the layer's, so it goes first.
        root_tool("Filter")
        tap(wait_for("Dasar", seconds=20, lowest=0.5), 2)
        tap(wait_for("Asli", seconds=20, lowest=0.5), 3)
        back_to_root()
        time.sleep(3)
        before = preview_red()
        tap(toolbar_item("Lapisan warna"), 2.5)
        tap(wait_for("Mono B&W", seconds=15), 2)
        saved("the layer is on the timeline", lambda d: any(t["stylePreset"].startswith("adjust:") for t in d["texts"]))
        back_to_root()
        time.sleep(4)
        after = preview_red()
        report.check("the preview under the layer has lost its red", before > 0.02 and after < before * 0.3,
                     f"share {before:.3f} to {after:.3f}")
        tap(wait_for("lapisan penyesuaian", seconds=15), 2)
        tap(wait_for("Hapus lapisan", seconds=15), 2)
        saved("the layer is removed", lambda d: not any(t["stylePreset"].startswith("adjust:") for t in d["texts"]))

    with report.step("background removal"):
        back_to_root()
        time.sleep(3)
        before = preview_red()
        try:
            clip_tool("Buang latar")
            saved("the cutout is saved", lambda d: main_clip(d)["cutout"] == "person")
            back_to_root()
            time.sleep(12)
            after = preview_red()
            screenshot("26a-cutout")
            # A test card has no people in it, so the model takes its bars away.
            report.check("the segmentation model changes the preview", before > 0.02 and after < before * 0.5,
                         f"share {before:.3f} to {after:.3f}")
            clip_tool("Kembalikan latar")
            saved("the background is back", lambda d: main_clip(d)["cutout"] == "")
        finally:
            restore("cutout", lambda: clip_tool("Kembalikan latar"))

    with report.step("auto reframe"):
        root_tool("Rasio aspek")
        tap(wait_for("9:16", seconds=15, lowest=0.5), 3)
        clip_tool("Bingkai otomatis")
        saved("the window has a path", lambda d: main_clip(d)["focusX"], seconds=120)
        screenshot("26-reframe")
        tap(toolbar_item("Lepas bingkai", anchor="Bagi"), 2)
        saved("the window is released", lambda d: not main_clip(d)["focusX"])
        root_tool("Rasio aspek")
        tap(wait_for("Asli", seconds=15, lowest=0.5), 3)

    with report.step("guides over the preview"):
        root_tool("Panduan")
        report.check("the safe zone is drawn", find(dump(), "Panduan area aman") is not None)
        screenshot("26b-guides")
        tap(toolbar_item("Panduan aktif"), 2)
        tap(toolbar_item("Panduan penggaris"), 2)
        report.check("the guides are off again", find(dump(), "Panduan area aman", contains=True) is None)

    with report.step("colour scopes of the frame"):
        root_tool("Skop warna")
        wait_for("Histogram warna", seconds=30)
        screenshot("26c-scopes")
        tap(toolbar_item("Tutup skop"), 2)
        report.check("the scopes close", find(dump(), "Histogram warna") is None)

    with report.step("a shaped mask"):
        back_to_root()
        time.sleep(2)
        before = preview_dark()
        def unmask():
            clip_tool("Topeng")
            tap(wait_for("Tidak Ada", seconds=20), 3)

        try:
            clip_tool("Topeng")
            tap(in_row("Bintang", "Tidak Ada"), 6)
            saved("the star mask is kept on the clip", lambda d: main_clip(d)["mask"].startswith("bentuk:star"))
            back_to_root()
            time.sleep(3)
            after = preview_dark()
            screenshot("26c-mask")
            report.check("the preview is cut to the shape", after > before + 0.03,
                         f"black {before:.2f} -> {after:.2f}")
            unmask()
        finally:
            restore("mask", unmask)

    with report.step("drawing over the picture"):
        root_tool("Gambar")
        pad = wait_for("Kanvas gambar", seconds=30)
        shell(f"input swipe {pad.x - 200} {pad.y} {pad.x + 200} {pad.y + 80} 500")
        time.sleep(1)
        screenshot("26d-drawing")
        tap(wait_for("Simpan", seconds=10), 3)
        saved("the drawing is an overlay at full size",
              lambda d: any(c["name"] == "Gambar" and c["lane"] > 0 and c["zoom"] == 1 for c in d["clips"]))
        root_tool("Gambar")
        tap(wait_for("Batal", seconds=20), 2)

    with report.step("picking several clips"):
        clip_tool("Pilih banyak")
        wait_for("klip dipilih", seconds=15, contains=True)
        screenshot("27-multiselect")
        tap(wait_for("Tutup pilihan", seconds=15), 2)

    with report.step("the media bin"):
        root_tool("Bin media")
        wait_for("Impor media", seconds=15)
        report.check("the bin marks the media the timeline uses", find(dump(), "Dipakai") is not None)
        screenshot("28-media-bin")
        tap(wait_for("✕", seconds=10, highest=0.3), 2)

    with report.step("a title, translated on the phone"):
        root_tool("Teks")
        tap(toolbar_item("Tambahkan teks", anchor="Tambahkan teks"), 2)
        tap(wait_for("Isi teks", seconds=15), 1)
        shell("input text Selamat%spagi")
        time.sleep(1)
        if "mInputShown=true" in shell("dumpsys input_method", check=False):
            shell("input keyevent 4")  # closes the keyboard, not the dialog
            time.sleep(1.5)
        tap(wait_for("Simpan", seconds=15), 2)
        saved("the title is saved", lambda d: any(t["text"] == "Selamat pagi" for t in d["texts"]))
        back_to_root()
        tap(toolbar_item("Teks"), 2)
        tap(toolbar_item("Terjemah subtitle", anchor="Tambahkan teks"), 2)
        tap(wait_for("Terjemahkan", seconds=15, contains=True), 2)
        # The language model is fetched once, from the network.
        saved("the translation goes under the words",
              lambda d: any(t["text"].startswith("Selamat pagi\n") for t in d["texts"]), seconds=240)
        screenshot("29-translated")

    with report.step("a marker, then slow motion on it"):
        back_to_root()
        scrub(0.35)
        tap(toolbar_item("Penanda"), 2)
        saved("the marker is saved", lambda d: any(0.2 < m < CLIP_SECONDS - 0.2 for m in d["markers"]))
        clip_tool("Kecepatan")
        tap(toolbar_item("Gerak halus", anchor="Normal"), 2)
        saved("smooth slow motion is saved", lambda d: main_clip(d)["smooth"])
        tap(toolbar_item("Halus aktif", anchor="Normal"), 2)
        tap(toolbar_item("Velocity ketukan", anchor="Normal"), 3)
        saved("the speed ramps onto the marker", lambda d: len(main_clip(d)["speedCurve"]) >= 3)
        screenshot("30-velocity")

    with report.step("splitting, and a transition on the cut"):
        clip_tool("Bagi")
        saved("the clip splits in two", lambda d: len([c for c in d["clips"] if c["lane"] == 0]) == 2)
        root_tool("Transisi")
        tap(wait_for("Larut", seconds=15), 3)
        saved("the transition is saved", lambda d: len(d["transitions"]) == 1)
        screenshot("31-transition")

    with report.step("a still of the frame"):
        export_other("Bingkai PNG", ".png", "video")
    with report.step("a GIF"):
        export_other("GIF", ".gif", "video")
    with report.step("the sound alone"):
        export_other("Audio saja", ".m4a", "audio")

    with report.step("a project is kept as a template"):
        back_to_root()
        name = draft()["name"]
        shell(f"am force-stop {package}")
        shell(f"am start -W -n {component}", timeout=180)
        tap(wait_for(f"Menu {name}", seconds=60), 2)
        tap(wait_for("Simpan sebagai templat", seconds=10), 2)
        kept = shell(f"run-as {package} ls files/templates", check=False)
        report.check("the template is written", ".json" in kept, kept.strip())
        screenshot("33-template")
        tap(wait_for(name, seconds=30, contains=True), 3)
        if not wait_for_editor(90):
            raise RuntimeError("the project did not reopen from the home screen")

    with report.step("a project with a missing file asks before it opens"):
        back_to_root()
        doc = draft()
        source, name = main_clip(doc)["sourcePath"], doc["name"]
        shell(f"am force-stop {package}")
        shell(f"run-as {package} mv '{source}' '{source}.away'")
        try:
            shell(f"am start -W -n {component}", timeout=180)
            wait_for("Media hilang", seconds=60, contains=True)
            screenshot("32-missing-media")
            report.ok("the missing file is named before anything is dropped")
            tap(wait_for("Batal", seconds=10), 2)
        finally:
            shell(f"run-as {package} mv '{source}.away' '{source}'", check=False)
        tap(wait_for(name, seconds=30, contains=True), 3)
        if not wait_for_editor(90):
            raise RuntimeError("the project did not reopen from the home screen")
        report.check("the project reopens with its clips", len(draft()["clips"]) == len(doc["clips"]))

    compound_and_timelines()
    track_heads()
    relight()
    short_clips()
    body_effect()
    new_effect()
    screen_recording()
    template_gallery(package, component)
    hardware_retime(package, component)
    retouch_sliders()
    camera_angles()
    photo_preview(package, component)
    gif_export(package, component)
    reverse_export(package, component)
    hands_on(package, component)
    reverse_curve_export(package, component)
    dub_english(package, component)
    local_captions(package, component)
    moving_sticker()


def relight():
    """A lamp on the clip changes the picture; flicker removal stores a correction per frame."""
    with report.step("a lamp on the clip"):
        clip_tool("Cahaya")
        before = preview_dark()
        try:
            tap(wait_for("Lampu kiri", seconds=15), 4)
            saved("the lamp is kept on the clip", lambda d: main_clip(d)["light"].startswith("lampu:"))
            screenshot("38-relight")
            report.note(f"black share {before:.2f} -> {preview_dark():.2f}")
            tap(wait_for("Hilangkan kedip", seconds=15), 3)
            saved("the flicker correction is measured", lambda d: len(main_clip(d)["deflicker"]) > 10, seconds=180)
            tap(wait_for("Kembalikan kedip", seconds=15), 3)
            saved("the correction comes off", lambda d: not main_clip(d)["deflicker"])
            tap(wait_for("Tanpa lampu", seconds=15), 3)
            saved("the lamp comes off", lambda d: not main_clip(d)["light"])
        finally:
            back_to_root()


def short_clips():
    """The test clip is too short to cut up, and the panel says so instead of making anything."""
    with report.step("short clips from a clip that is too short"):
        kept = len(draft().get("timelines", []))
        clip_tool("Klip pendek")
        try:
            tap(wait_for("15 dtk", seconds=15), 1)
            tap(wait_for("Buat klip pendek", seconds=15), 2)
            wait_for("terlalu pendek", seconds=30, contains=True)
            screenshot("39-short-clips")
            report.check("no timeline is made from a clip too short", len(draft().get("timelines", [])) == kept, "")
        finally:
            back_to_root()


def body_effect():
    """With nobody in the test card, the spotlight darkens all of it; taken off, it comes back."""
    with report.step("an effect that follows people"):
        clip_tool("Efek tubuh")
        try:
            time.sleep(3)
            before = preview_red()
            tap(wait_for("Sorot", seconds=15), 8)
            saved("the body effect is saved", lambda d: any(c["bodyFx"] == "sorot" for c in d["clips"]))
            after = preview_red()
            screenshot("41-body-effect")
            report.check("the preview darkens around people", before > 0.02 and after < before * 0.3,
                         f"red {before:.3f} to {after:.3f}")
            tap(wait_for("Tanpa efek", seconds=15), 4)
            saved("the body effect comes off", lambda d: not any(c["bodyFx"] for c in d["clips"]))
        finally:
            back_to_root()


def new_effect():
    """The shader only compiles on a device: two colours leave the test card no red, and not black."""
    def tile():
        width, height = screen_size()
        for _ in range(12):
            node = find(dump(), "Efek Dua Warna")
            # A sliver at the bottom edge is listed too, and a tap on it does not reach the tile.
            if node and node.height > height * 0.08:
                return node
            shell(f"input swipe {width // 2} {int(height * 0.9)} {width // 2} {int(height * 0.72)} 500")
            time.sleep(1)
        raise RuntimeError("the two-colour effect was not found in the list")

    with report.step("one of the newer effects"):
        root_tool("Efek")
        try:
            wait_for("Efek Halo Blur", seconds=15)
            node = tile()
            before, dark = preview_red(), preview_dark()
            tap(node, 6)
            saved("the two-colour effect is on the project", lambda d: "Dua Warna" in d["effects"])
            after = settled(preview_red, lambda red: red < before * 0.3)
            darker = preview_dark()
            screenshot("42-new-effect")
            report.check("the shader draws it", before > 0.02 and after < before * 0.3 and darker < dark + 0.3,
                         f"red {before:.3f} to {after:.3f}, black {dark:.3f} to {darker:.3f}")
            # Back to the top of the list, where the sliders of the effects that are on are.
            width, height = screen_size()
            for _ in range(8):
                if find(dump(), "Atur"):
                    break
                shell(f"input swipe {width // 2} {int(height * 0.74)} {width // 2} {int(height * 0.92)} 300")
                time.sleep(1)
            tap(wait_for("Atur", seconds=10), 2)
            tap(wait_for("Warna Dua Warna", seconds=10), 3)
            saved("its colour slider is saved", lambda d: any(e.startswith("Dua Warna;w=") for e in d["effects"]))
            tap(tile(), 3)
            saved("the two-colour effect comes off",
                  lambda d: not any(e.startswith("Dua Warna") for e in d["effects"]))
        finally:
            back_to_root()


def screen_recording():
    """A few seconds of the screen, agreed to in the system's own dialog, become a clip."""
    with report.step("recording the screen"):
        count = len(draft()["clips"])
        root_tool("Rekam layar")
        try:
            tap(wait_for("Tanpa suara", seconds=15), 3)
            deadline = time.time() + 30
            while True:
                nodes = dump()
                agree = find(nodes, "Start now") or find(nodes, "Start")
                if agree:
                    break
                if time.time() > deadline:
                    screenshot("40-screen-consent")
                    raise RuntimeError("the system did not ask to record the screen")
                time.sleep(2)
            tap(agree, 8)
            screenshot("40-screen-recording")
            tap(toolbar_item("Stop rekam"), 4)
            saved("the recording becomes a clip",
                  lambda d: len(d["clips"]) == count + 1 and any("_Layar" in c["sourcePath"] for c in d["clips"]),
                  seconds=90)
        finally:
            back_to_root()


def track_heads():
    """A hidden row leaves the picture, and a locked row keeps its clips."""
    with report.step("hiding the video track blacks the preview"):
        root_tool("Trek")
        before = preview_dark()
        try:
            tap(in_row("Sembunyikan video", "Kunci video"), 3)
            saved("the hidden track is saved", lambda d: "main:hide" in d.get("laneFlags", []))
            after = settled(preview_dark, lambda dark: dark > before + 0.1)
            screenshot("37-track-hidden")
            report.check("the preview loses the hidden track", after > before + 0.1, f"black {before:.2f} -> {after:.2f}")
            tap(in_row("Tersembunyi: video", "Kunci video"), 3)
            saved("the track shows again", lambda d: "main:hide" not in d.get("laneFlags", []))
        finally:
            back_to_root()

    with report.step("a locked track refuses a change"):
        root_tool("Trek")
        tap(in_row("Kunci video", "Sembunyikan video"), 2)
        saved("the lock is saved", lambda d: "main:lock" in d.get("laneFlags", []))
        try:
            clip_tool("Nonaktifkan")
            time.sleep(3)
            report.check("a clip on a locked track cannot be switched off", not main_clip(draft())["off"])
        finally:
            root_tool("Trek")
            tap(in_row("Terkunci: video", "Sembunyikan video"), 2)
            saved("the track is unlocked", lambda d: "main:lock" not in d.get("laneFlags", []))
            restore("off", lambda: clip_tool("Aktifkan"))
            back_to_root()


def compound_and_timelines():
    """A compound clip is rendered, opened, closed and taken apart; a second timeline is kept."""

    def sources(doc):
        return sorted(c["sourcePath"] for c in doc["clips"])

    def compounds(doc):
        return [c for c in doc["clips"] if "/majemuk-" in c["sourcePath"]]

    with report.step("a clip becomes a compound clip and comes apart"):
        before = sources(draft())
        # The project was just opened, so the first clip on the main track is the selected one.
        clip_tool("Klip majemuk")
        saved("the clip plays a render of its contents", compounds, seconds=240)
        render = compounds(draft())[0]["sourcePath"]
        screenshot("34-compound")
        clip_tool("Buka majemuk")
        saved("its contents open", lambda d: d.get("openRender") == render)
        screenshot("35-compound-open")
        tap(wait_for("Selesai majemuk", seconds=20), 3)
        saved("closing renders the contents again",
              lambda d: not d.get("openRender") and compounds(d) and compounds(d)[0]["sourcePath"] != render, seconds=240)
        clip_tool("Urai majemuk")
        saved("the clips come back", lambda d: sources(d) == before)

    with report.step("a second timeline in the project"):
        root_tool("Linimasa")
        tap(wait_for("Linimasa baru", seconds=15), 3)
        saved("the new timeline is empty and the first is kept",
              lambda d: not d["clips"] and any(t["content"]["clips"] for t in d["timelines"]))
        screenshot("36-timelines")
        tap(wait_for("Linimasa 1", seconds=15, contains=True), 3)
        saved("switching back brings the clips", lambda d: d["clips"] and d.get("timelineId", "tl_1") == "tl_1")
        back_to_root()


def open_file(package, component, path):
    """Starts a project of its own from a file of ours, through the app's `import` extra: the
    system picker would offer whatever the earlier steps left in the gallery."""
    name = os.path.basename(path)
    adb("push", path, f"/data/local/tmp/{name}")
    shell(f"chmod 644 /data/local/tmp/{name}")
    shell(f"run-as {package} cp /data/local/tmp/{name} files/{name}")
    shell(f"am force-stop {package}")
    shell(f"am start -W -n {component} --es import /data/user/0/{package}/files/{name}", timeout=180)
    if not wait_for_editor(120):
        raise RuntimeError(f"the editor did not open on {name}")
    time.sleep(3)


def hardware_export(package, picture):
    """Exports the open project and says which files appeared and what the encoder warned of."""
    back_to_root()
    tap(wait_for("Ekspor", highest=0.2), 2)
    for choice in ("720P", "maks 30fps"):
        tap(wait_for(choice, seconds=15), 1)
    shell("logcat -c", check=False)  # only this export's warnings are of interest
    new = gallery_export(package)
    screenshot(picture)
    if find(dump(), "Lanjut di CapCut"):
        tap(wait_for("Selesai", seconds=10), 2)
    return new, shell("logcat -d -s CipCitExport:W", check=False)


def template_gallery(package, component):
    """The template tab draws the app's own templates and plays the one opened."""
    with report.step("the template gallery"):
        back_to_root()
        name = draft()["name"]
        shell(f"am force-stop {package}")
        shell(f"am start -W -n {component}", timeout=180)
        wait_for("Video baru", seconds=120)
        tap(wait_for("Template", seconds=20, lowest=BAR), 3)
        # The tab opens on the CapCut search. Its catalogue needs the network and a connect tap;
        # the search and link field is there before that.
        wait_for("Hubungkan dengan CapCut", seconds=20)
        beside = wait_for("Dari videoku", seconds=10)
        # The placeholder lies under the field, so the field is proven by typing into it.
        shell(f"input tap {screen_size()[0] // 4} {beside.y}")
        time.sleep(2)
        shell("input text slowmo")
        wait_for("slowmo", seconds=15, contains=True)
        screenshot("43-template-capcut")
        report.ok("the template tab keeps the CapCut search, link field and Dari videoku")
        if "mInputShown=true" in shell("dumpsys input_method", check=False):
            shell("input keyevent 4")
            time.sleep(2)
        tap(wait_for("Templat CipCit", seconds=10), 3)
        wait_for("Semua", seconds=20)
        screenshot("43-template-gallery")
        tap(wait_for("Lihat templat Vlog harian", seconds=20), 3)
        wait_for("Pakai templat", seconds=20)
        screenshot("44-template-detail")
        report.ok("a template opens with its preview and the button for the media")
        tap(wait_for("Kembali", seconds=10), 2)
        tap(wait_for("Edit", seconds=10, lowest=BAR), 3)
        tap(wait_for(name, seconds=30, contains=True), 3)
        if not wait_for_editor(90):
            raise RuntimeError("the project did not reopen from the home screen")


def retouch_sliders():
    with report.step("the retouch sliders"):
        clip_tool("Retouch")
        tap(wait_for("Cerahkan Kulit", seconds=15), 3)
        saved("brightening is saved on the skin retouch",
              lambda d: any(e.startswith("SkinSmooth:0;b=") for e in d["effects"]))
        screenshot("46-retouch")
        tap(wait_for("Reset", seconds=10, contains=True), 3)
        saved("reset takes it off", lambda d: not any(e.startswith("SkinSmooth") for e in d["effects"]))
        tap(wait_for("Bentuk wajah", seconds=10), 2)
        tap(wait_for("Mata tegak", seconds=10), 3)
        saved("the face shape is saved with the project",
              lambda d: any(e.startswith("FaceShape:") for e in d["effects"]))
        tap(wait_for("Reset", seconds=10, contains=True), 3)
        saved("reset takes the face shape off", lambda d: not any(e.startswith("FaceShape") for e in d["effects"]))
        back_to_root()


def photo_preview(package, component):
    """A still has its own preview path: an effect and a shaped mask are looked for on screen."""
    with report.step("a photo opens as its own project"):
        photo = os.path.join(out, "cipcit-photo.png")
        run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc2=s=1280x720", "-frames:v", "1", photo])
        open_file(package, component, photo)
        saved("the photo is the project's clip", lambda d: main_clip(d)["sourcePath"].endswith(".png"))

    with report.step("an effect and a mask show on the photo"):
        time.sleep(3)
        red = preview_red()
        root_tool("Efek")
        tap(wait_for("Efek Hitam Putih", seconds=15), 3)
        saved("the effect is on the photo project", lambda d: any(e.startswith("Hitam Putih") for e in d["effects"]))
        back_to_root()
        grey = settled(preview_red, lambda now: now < red * 0.3)
        screenshot("47-photo-effect")
        report.check("the photo preview shows the effect", red > 0.02 and grey < red * 0.3, f"red {red:.3f} to {grey:.3f}")
        before = preview_dark()
        clip_tool("Topeng")
        tap(in_row("Bintang", "Tidak Ada"), 6)
        saved("the star mask is kept on the photo", lambda d: main_clip(d)["mask"].startswith("bentuk:star"))
        back_to_root()
        after = settled(preview_dark, lambda now: now > before + 0.03)
        screenshot("48-photo-mask")
        report.check("the photo preview is cut to the shape", after > before + 0.03, f"black {before:.2f} -> {after:.2f}")


def camera_angles():
    with report.step("cutting between two camera angles"):
        back_to_root()
        scrub(-1.0)
        shell(f"input tap {int(screen_size()[0] * 0.6)} {video_row()}")
        time.sleep(2)
        clip_tool("Jadikan overlay")
        saved("one clip becomes a second angle", lambda d: any(
            c["lane"] > 0 and c["start"] < 0.05 and c["name"] != "Gambar" for c in d["clips"]))
        clip_tool("Sudut kamera")
        tap(wait_for("Utama", seconds=15), 3)
        saved("cutting to the main camera hides the second", lambda d: any(c["lane"] > 0 and c["off"] for c in d["clips"]))
        screenshot("49-camera-angles")
        tap(wait_for("Kamera 2", seconds=10), 3)
        saved("cutting back shows it again", lambda d: not any(c["lane"] > 0 and c["off"] for c in d["clips"]))
        back_to_root()


def hardware_retime(package, component):
    """A speed curve and a held frame leave through the hardware encoder."""
    with report.step("a new project for the retimed export"):
        open_file(package, component, os.path.join(out, CLIP))
        saved("it holds the test video", lambda d: main_clip(d)["duration"] > CLIP_SECONDS - 0.5)

    with report.step("a speed curve and a held frame export in hardware"):
        clip_tool("Kecepatan")
        tap(toolbar_item("Efek kecepatan", anchor="Normal"), 2)
        tap(wait_for("Montase", seconds=15), 3)
        saved("the curve is on the clip", lambda d: len(main_clip(d)["speedCurve"]) >= 3)
        back_to_root()
        # Short of the end of the curved clip, even with the swipe's fling.
        scrub(0.35)
        clip_tool("Bagi")
        saved("the curved clip splits", lambda d: len([c for c in d["clips"] if c["lane"] == 0]) == 2)
        clip_tool("Bekukan")
        saved("one half holds a frame", lambda d: any(c["frozen"] for c in d["clips"]))
        length = sum(c["duration"] for c in draft()["clips"] if c["lane"] == 0)
        new, fell_back = hardware_export(package, "45-retimed-export")
        local = os.path.join(out, "cipcit-retimed.mp4")
        adb("pull", max(new, key=new.get), local, timeout=600)
        facts = json.loads(run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "json", local],
                               capture_output=True, text=True).stdout)
        duration = float(facts["format"]["duration"])
        report.check("the retimed video is as long as the timeline", abs(duration - length) < 0.6,
                     f"{duration:.2f} s for {length:.2f} s")
        report.check("it was encoded in hardware", "fell back" not in fell_back, fell_back[:600])


def gif_export(package, component):
    """Media3 loads no GIF as a picture, so the encoder is handed the clip's first frame."""
    with report.step("a GIF clip is encoded in hardware"):
        gif = os.path.join(out, "cipcit-still.gif")
        run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc2=s=640x360:r=5:d=1", gif])
        open_file(package, component, gif)
        new, fell_back = hardware_export(package, "50-gif-export")
        report.check("the GIF clip is exported", bool(new), ", ".join(new))
        report.check("the GIF clip did not fall back to software", "fell back" not in fell_back, fell_back[:600])


def reverse_export(package, component):
    """A clip that is red then blue has to come out blue then red, by way of the hardware encoder."""
    from PIL import Image

    with report.step("a reversed clip is encoded in hardware"):
        source = os.path.join(out, "cipcit-reverse.mp4")
        run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "color=red:s=640x360:r=30:d=1.5",
             "-f", "lavfi", "-i", "color=blue:s=640x360:r=30:d=1.5", "-f", "lavfi", "-i", "sine=d=3",
             "-filter_complex", "[0][1]concat=n=2:v=1[v]", "-map", "[v]", "-map", "2:a",
             "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", source])
        open_file(package, component, source)
        clip_tool("Balik")
        saved("the draft holds the reversed clip", lambda d: d["clips"][0]["reversed"])
        new, fell_back = hardware_export(package, "51-reverse-export")
        report.check("the reversed clip is exported", bool(new), ", ".join(new))
        report.check("the reversed clip did not fall back to software", "fell back" not in fell_back, fell_back[:600])
        local = os.path.join(out, "reversed.mp4")
        adb("pull", sorted(new)[0], local, timeout=300)
        colours = []
        for at in ("0.3", "2.7"):
            frame = os.path.join(out, f"reversed-{at}.png")
            run(["ffmpeg", "-v", "error", "-y", "-ss", at, "-i", local, "-frames:v", "1", frame])
            with Image.open(frame) as picture:
                colours.append(picture.convert("RGB").getpixel((picture.width // 2, picture.height // 2)))
        report.check("the footage runs backwards", colours[0][2] > 150 > colours[0][0]
                     and colours[1][0] > 150 > colours[1][2], str(colours))
        kinds = run(["ffprobe", "-v", "error", "-show_entries", "stream=codec_type", "-of", "csv=p=0", local],
                    capture_output=True, text=True).stdout.split()
        report.check("the reversed clip keeps its sound", "audio" in kinds, str(kinds))


def pitch_of(path, start, length):
    """The frequency of a pure tone in a stretch of a file, from how often it crosses zero."""
    raw = run(["ffmpeg", "-v", "error", "-ss", str(start), "-t", str(length), "-i", path, "-vn", "-ac", "1",
               "-ar", "48000", "-f", "s16le", "-"], capture_output=True).stdout
    samples = [int.from_bytes(raw[i:i + 2], "little", signed=True) for i in range(0, len(raw) - 1, 2)]
    rising = sum(1 for a, b in zip(samples, samples[1:]) if a < 0 <= b)
    return rising / (len(samples) / 48000.0) if samples else 0.0


def reverse_curve_export(package, component):
    """Backwards and on a speed curve at once: hardware, the right way round, the same pitch."""
    from PIL import Image

    with report.step("a reversed clip on a speed curve is encoded in hardware"):
        source = os.path.join(out, "cipcit-reverse-curve.mp4")
        run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "color=red:s=640x360:r=30:d=1.5",
             "-f", "lavfi", "-i", "color=blue:s=640x360:r=30:d=1.5", "-f", "lavfi", "-i", "sine=f=440:d=3",
             "-filter_complex", "[0][1]concat=n=2:v=1[v]", "-map", "[v]", "-map", "2:a",
             "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", source])
        open_file(package, component, source)
        clip_tool("Balik")
        saved("the clip is reversed", lambda d: d["clips"][0]["reversed"])
        clip_tool("Kecepatan")
        tap(toolbar_item("Efek kecepatan", anchor="Normal"), 2)
        tap(wait_for("Montase", seconds=15), 3)
        saved("the reversed clip has the curve", lambda d: len(main_clip(d)["speedCurve"]) >= 3)
        length = main_clip(draft())["duration"]
        new, fell_back = hardware_export(package, "53-reverse-curve-export")
        report.check("it did not fall back to software", bool(new) and "fell back" not in fell_back, fell_back[:600])
        local = os.path.join(out, "reverse-curve.mp4")
        adb("pull", sorted(new)[0], local, timeout=300)
        facts = json.loads(run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "json", local],
                               capture_output=True, text=True).stdout)
        duration = float(facts["format"]["duration"])
        report.check("the curve sets the length", abs(duration - length) < 0.4, f"{duration:.2f} s for {length:.2f} s")
        colours = []
        for at in (0.2, duration - 0.3):
            frame = os.path.join(out, f"reverse-curve-{at:.1f}.png")
            run(["ffmpeg", "-v", "error", "-y", "-ss", str(at), "-i", local, "-frames:v", "1", frame])
            with Image.open(frame) as picture:
                colours.append(picture.convert("RGB").getpixel((picture.width // 2, picture.height // 2)))
        report.check("the curved footage runs backwards", colours[0][2] > 150 > colours[0][0]
                     and colours[1][0] > 150 > colours[1][2], str(colours))
        # The middle of this curve plays about 1.8 times as fast, which would raise 440 Hz to 790.
        heard = pitch_of(local, duration / 2 - 0.15, 0.3)
        report.check("the tone keeps its pitch through the curve", 400 < heard < 480, f"{heard:.0f} Hz")


def dub_english(package, component):
    """Speech made by ffmpeg is heard, translated and spoken again, all on the phone."""
    with report.step("a clip's speech is dubbed into English"):
        source = os.path.join(out, "cipcit-speech.mp4")
        words = "Good morning everyone. Today we are going to cook fried rice."
        made = subprocess.run(
            ["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", f"flite=text='{words}':voice=slt",
             "-f", "lavfi", "-i", "testsrc2=s=640x360:r=30", "-shortest", "-map", "1:v", "-map", "0:a",
             "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", source], capture_output=True, text=True)
        engines = shell("cmd package query-services -a android.intent.action.TTS_SERVICE", check=False)
        if made.returncode != 0 or "packageName=" not in engines:
            report.note("no way to make speech or to speak it here; dubbing stays unproven")
            return
        open_file(package, component, source)
        back_to_root()
        tap(toolbar_item("Audio"), 3)
        tap(toolbar_item("Alih suara\nInggris", anchor="Suara"), 3)
        tap(wait_for("Alihkan suara", seconds=20), 2)
        # Two models are fetched on first use, then the clip is heard and spoken.
        done = wait_draft(lambda d: any("alih-suara" in a["sourcePath"] for a in d.get("audios", [])), 420)
        screenshot("58-dubbed")
        if done is None and find(dump(), "Suara bahasa Inggris belum terpasang", contains=True):
            report.note("this system image has no English voice; dubbing stays unproven")
            return
        report.check("the English voice is on an audio track", done is not None,
                     " | ".join(n.text for n in dump() if n.text)[:300])
        saved("the original voice is turned down", lambda d: main_clip(d)["volume"] < 0.2)


def local_captions(package, component):
    """Subtitles written by the phone's own recognition, from the speech the dubbing step made."""
    with report.step("subtitles are written from a clip's speech"):
        source = os.path.join(out, "cipcit-speech.mp4")
        if not os.path.exists(source):
            report.note("no way to make speech here; local captions stay unproven")
            return
        open_file(package, component, source)
        back_to_root()
        root_tool("Teks")
        tap(toolbar_item("Subtitle otomatis", anchor="Tambahkan teks"), 3)
        tap(wait_for("Buat subtitle", seconds=20, contains=True), 2)
        heard = ("morning", "today", "cook", "rice", "everyone")
        done = wait_draft(lambda d: any(w in t["text"].lower() for t in d.get("texts", []) for w in heard), 300)
        screenshot("59-local-captions")
        report.check("words that were said are on the timeline", done is not None,
                     " | ".join(n.text for n in dump() if n.text)[:300])


def moving_sticker():
    with report.step("an animated sticker is added from the sticker dialog"):
        back_to_root()
        tap(toolbar_item("Stiker"), 3)
        width, height = screen_size()
        found = None
        for _ in range(6):
            found = find(dump(), "Konfeti")
            if found:
                break
            shell(f"input swipe {width // 2} {int(height * 0.68)} {width // 2} {int(height * 0.34)} 400")
            time.sleep(1)
        if not found:
            raise RuntimeError("no confetti sticker in the dialog")
        tap(found, 2)
        screenshot("60-moving-sticker")
        tap(wait_for("Tambahkan", seconds=15), 4)
        saved("the animated sticker is on the timeline",
              lambda d: any(t["stylePreset"].startswith("Sticker:confetti") for t in d.get("texts", [])), 30)
        if not wait_for_editor(30):
            raise RuntimeError("the editor did not come back after adding the sticker")


def check_logcat(path, package):
    with open(path, encoding="utf-8", errors="replace") as handle:
        lines = handle.read().splitlines()
    crashes = []
    for index, line in enumerate(lines):
        if "FATAL EXCEPTION" in line and any(package in later for later in lines[index:index + 6]):
            crashes.append(" / ".join(lines[index:index + 8]))
        elif f"ANR in {package}" in line or f">>> {package} <<<" in line:
            crashes.append(line)
    report.check("no crash and no ANR in logcat", not crashes, crashes[0][:600] if crashes else "")


def hands_on(package, component):
    """The controls the editor shows, used as a person would: several picks, the cover, the cut
    button, play, typed transform, the microphone, the speech engine, and the export's codec."""
    with report.step("two picks from the photo picker make two clips"):
        back_to_root()
        shell(f"am force-stop {package}")
        shell(f"am start -W -n {component}", timeout=180)
        tap(wait_for("Video baru", seconds=120), 3)
        items = picker_items()
        if len(items) < 2:
            raise RuntimeError("the picker shows one item only")
        # Tiles of one size in a grid: two different places, so two different files.
        tap(items[0], 2)
        tap(items[1], 2)
        screenshot("52-two-picks")
        if not confirm_picker():
            raise RuntimeError(f"no Add button after tapping {[(n.x, n.y) for n in items[:2]]}")
        if not wait_for_editor(90):
            raise RuntimeError("the editor did not open after picking two items")
        saved("the draft holds both picks on the main track",
              lambda d: len([c for c in d["clips"] if c["lane"] == 0]) == 2, 60)

    with report.step("the cover is set from a frame of the video"):
        back_to_root()
        tap(wait_for("Sampul", seconds=20), 3)
        wait_for("Pembuat Sampul", seconds=60)
        time.sleep(3)  # the preview is drawn before it can be saved
        screenshot("53-cover")
        tap(wait_for("Simpan", seconds=20, highest=0.2), 4)
        saved("the project has its cover", lambda d: d.get("coverImagePath"), 60)
        if not wait_for_editor(30):
            raise RuntimeError("the editor did not come back after the cover")

    with report.step("the button on a cut opens its transitions"):
        back_to_root()
        # There is no cut without two clips, whatever the steps before left.
        if len([c for c in draft().get("clips", []) if c["lane"] == 0]) < 2:
            scrub(0.15)
            clip_tool("Bagi")
            saved("the clip splits in two", lambda d: len([c for c in d["clips"] if c["lane"] == 0]) == 2)
            back_to_root()
            scrub(-0.7)
        # The cut can lie to the right of the screen while the playhead is at the start.
        for _ in range(8):
            if find(dump(), "Transisi di", contains=True):
                break
            scrub(0.4)
        tap(wait_for("Transisi di", seconds=20, contains=True), 3)
        wait_for("Larut silang", seconds=20, contains=True)
        screenshot("54-cut-button")
        report.ok("the button on the cut opens the transition panel")

    with report.step("play moves the playhead and pause stops it"):
        back_to_root()

        def playhead():
            nodes = dump()
            total = next(n for n in nodes if n.text.startswith("/ "))
            return next(n.text for n in nodes if n.x < total.x and abs(n.y - total.y) < 20 and n.text)

        for _ in range(4):  # back to the start, so that playing has somewhere to go
            scrub(-0.7)
        before = playhead()
        button = wait_for("Putar pratinjau", seconds=10)
        tap(button, 1.5)
        tap(button, 2)
        after = playhead()
        report.check("playing moved the playhead", after != before, f"{before} to {after}")
        time.sleep(2)
        report.check("pausing holds it", find(dump(), "Putar pratinjau") is not None and playhead() == after, after)

    with report.step("a scale stepped by one is written to the clip"):
        clip_tool("Putar/Cermin")
        label = wait_for("Skala (%)", seconds=20)
        plus = min((n for n in dump() if n.text == "+"), key=lambda n: abs(n.y - label.y))
        before = main_clip(draft())["zoom"]
        tap(plus, 2)
        screenshot("55-transform-numbers")
        saved("the clip is one percent larger",
              lambda d: any(abs(c["zoom"] - before - 0.01) < 1e-6 for c in d["clips"] if c["lane"] == 0))

    with report.step("a voice recording lands on the timeline"):
        back_to_root()
        tap(toolbar_item("Audio"), 3)
        tap(toolbar_item("Rekam", anchor="Suara"), 3)
        tap(wait_for("Mulai Rekam Suara", seconds=20), 4)
        tap(wait_for("Berhenti & Pasang", seconds=20, contains=True), 3)
        screenshot("56-recording")
        saved("the recording is on an audio track",
              lambda d: any("rec_" in a["sourcePath"] for a in d.get("audios", [])), 30)

    with report.step("typed words become a voice clip"):
        engines = shell("cmd package query-services -a android.intent.action.TTS_SERVICE", check=False)
        if "packageName=" not in engines:
            report.note("this system image has no speech engine; text to speech stays unproven")
        else:
            back_to_root()
            tap(toolbar_item("Audio"), 3)
            tap(toolbar_item("Teks ke\nsuara", anchor="Suara"), 5)
            button = wait_for("Buat suara", seconds=20)
            # The field sits right above the button, and its hint is not in the window dump.
            density = int(re.findall(r"\d+", shell("wm density"))[-1]) / 160
            shell(f"input tap {screen_size()[0] // 2} {int(button.y - 56 * density)}")
            time.sleep(2)
            shell("input text halo%sdunia")
            time.sleep(2)
            if "mInputShown=true" in shell("dumpsys input_method", check=False):
                shell("input keyevent 4")
                time.sleep(2)
            tap(wait_for("Buat suara", seconds=10), 3)
            screenshot("57-speech")
            saved("the spoken words are on an audio track",
                  lambda d: any("suara-" in a["sourcePath"] for a in d.get("audios", [])), 60)

    # Under the unit tests' window simulation this dialog lays itself out without end; on a device
    # that would be frames drawn for as long as it is open.
    with report.step("the open text editor rests while nothing is typed"):
        def frames():
            time.sleep(3)  # whatever was opening or closing has finished
            shell(f"dumpsys gfxinfo {PACKAGE} reset", check=False)
            time.sleep(4)
            stats = shell(f"dumpsys gfxinfo {PACKAGE}", check=False)
            return int(re.search(r"Total frames rendered: (\d+)", stats)[1])

        back_to_root()
        closed = frames()
        root_tool("Teks")
        tap(toolbar_item("Tambahkan teks", anchor="Tambahkan teks"), 2)
        wait_for("Isi teks", seconds=15)
        screenshot("59-text-editor-resting")
        opened = frames()
        report.check("the open text editor does not draw on and on", opened < 30,
                     f"{opened} frames in 4 s, {closed} with it closed")
        tap(wait_for("Batal", seconds=10), 2)

    with report.step("an HEVC export, shared with the phone's own apps"):
        back_to_root()
        tap(wait_for("Ekspor", highest=0.2), 2)
        for choice in ("720P", "maks 30fps", "HEVC (lebih kecil)"):
            tap(wait_for(choice, seconds=15), 1)
        new = gallery_export(package)
        tap(wait_for("Bagikan", seconds=20), 4)
        top = shell("dumpsys activity activities", check=False)
        screenshot("58-share")
        report.check("sharing opens the system's list of apps",
                     "ChooserActivity" in top or "intentresolver" in top, "")
        shell("input keyevent 4")
        time.sleep(2)
        codecs = shell("cat /apex/com.android.media.swcodec/etc/media_codecs.xml "
                       "/vendor/etc/media_codecs*.xml 2>/dev/null", check=False)
        local = os.path.join(out, "hevc.mp4")
        adb("pull", max(new, key=new.get), local, timeout=300)
        codec = run(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=codec_name",
                     "-of", "csv=p=0", local], capture_output=True, text=True).stdout.strip()
        if "hevc.encoder" in codecs:
            report.check("the file is HEVC, as chosen", codec == "hevc", codec)
        else:
            report.note(f"this system image lists no HEVC encoder; the export came out as {codec}")
        # The next export of this session is H.264 again.
        back_to_root()
        tap(wait_for("Ekspor", highest=0.2), 2)
        tap(wait_for("H.264", seconds=15), 1)
        tap(wait_for("✕", seconds=10), 2)


def main():
    adb("wait-for-device", timeout=300)
    package = package_of(apk)
    report.check("the APK's application id is app.cipcit.editor", package == PACKAGE, package)
    adb("install", "-r", "-g", apk, timeout=600)
    # A slow runner makes the launcher "not respond", and its dialog dims every
    # screenshot. The app's own ANRs are still caught in logcat.
    shell("settings put global hide_error_dialogs 1", check=False)
    adb("logcat", "-G", "16M", check=False)
    adb("logcat", "-c", check=False)
    log_path = os.path.join(out, "logcat.txt")
    recorder = Recorder()
    with open(log_path, "wb") as log_file:
        logcat = subprocess.Popen(["adb", "logcat", "-v", "threadtime", "-b", "main,system,crash"], stdout=log_file)
        try:
            recorder.thread.start()
            with report.step("a test clip in the device's gallery"):
                make_clip()
            component = launcher(package)
            shell("input keyevent 82", check=False)
            shell(f"am start -W -n {component}", timeout=180)
            with report.step("home screen"):
                wait_for("Video baru", seconds=120)
                screenshot("01-home")
            opened = False
            with report.step("the editor opens on the new project"):
                open_project(component, package)
                time.sleep(4)
                screenshot("03-editor")
                opened = True
            if opened:
                panels()
                pack_art()
                with report.step("export"):
                    export(package)
                open_library(package)
                features(package, component)
            report.check("the app's process is alive at the end", bool(shell(f"pidof {package}", check=False).strip()))
        except Exception as error:  # noqa: BLE001 - reported, then the evidence is kept
            report.fail("the run", f"{type(error).__name__}: {error}")
        finally:
            try:
                screenshot("99-last-screen")
                recorder.finish()
            finally:
                time.sleep(2)
                logcat.terminate()
                logcat.wait(timeout=30)
    check_logcat(log_path, package)
    return report.finish()


if __name__ == "__main__":
    sys.exit(main())
