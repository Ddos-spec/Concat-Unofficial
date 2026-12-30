#!/usr/bin/env python3
"""Drives the CipCit Android app on an emulator with adb and uiautomator.

    python3 scripts/ci/cipcit_android.py APK OUTDIR

Home, a new project on a clip ffmpeg makes here, every tool of the editor's
bottom toolbar, then an export; the exported MP4 is pulled and checked with
ffprobe. OUTDIR gets the screenshots, a screen recording, logcat and the MP4.
The labels are the app's own Indonesian ones. Needs adb, aapt2, ffmpeg,
ffprobe and Pillow, and one booted device.
"""
import functools
import glob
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

report = Report("CipCit on an Android emulator")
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
    return all(find(nodes, label, lowest=0.7) for label in ("Teks", "Stiker", "Transisi"))


def wait_for_editor(seconds):
    deadline = time.time() + seconds
    while time.time() < deadline:
        if editor_is_up(dump()):
            return True
        time.sleep(2)
    return False


def pick_clip():
    """Chooses the only video in Android's photo picker."""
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
    screenshot("02-photo-picker")
    width, height = screen_size()
    thumbs = [n for n in picker if re.search(r"^(Video|Media) |taken on|" + re.escape(CLIP), n.desc + " " + n.text)
              or n.rid.endswith("icon_thumbnail")]
    if not thumbs:
        thumbs = [n for n in picker if n.clickable and n.y > height * 0.15
                  and width / 5 < n.width < width / 2 and 0.8 < n.height / max(n.width, 1) < 1.25]
    if not thumbs:
        raise RuntimeError("no video thumbnail in the picker")
    tap(min(thumbs, key=lambda n: (n.y, n.x)), 3)
    for node in dump():
        if (node.text.startswith(("Add", "Done")) or node.desc in ("Add", "Done")) and node.y > height * 0.7:
            tap(node, 3)
            break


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


def back_to_root():
    for _ in range(8):
        nodes = dump()
        if editor_is_up(nodes):
            return
        # "✕" in the top bar closes the editor itself, so only a panel's counts.
        close = find(nodes, "Batal") or find(nodes, "‹", lowest=0.5) \
            or find(nodes, "✓", lowest=0.4) or find(nodes, "✕", lowest=0.4)
        if close:
            tap(close, 2)
        else:
            shell("input keyevent 4")
            time.sleep(2)
    raise RuntimeError("could not get back to the editor's root toolbar")


def toolbar_item(label):
    """Finds a root toolbar item, sliding the toolbar both ways for it."""
    width, _ = screen_size()
    nodes = dump()
    bar_y = find(nodes, "Teks", lowest=0.7)
    bar_y = bar_y.y if bar_y else None
    for direction in (None,) + (-1,) * 4 + (1,) * 8:
        if direction is not None and bar_y:
            start, end = (0.8, 0.3) if direction < 0 else (0.3, 0.8)
            shell(f"input swipe {int(width * start)} {bar_y} {int(width * end)} {bar_y} 300")
            time.sleep(1)
            nodes = dump()
        node = find(nodes, label, lowest=0.7)
        # A label half off the edge takes the tap badly.
        if node and width * 0.04 < node.x < width * 0.96:
            return node
    raise RuntimeError(f"no {label!r} in the bottom toolbar")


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


def export(package):
    back_to_root()
    tap(wait_for("Ekspor", highest=0.2), 2)
    button = wait_for("Ekspor ke Galeri", contains=True)
    for choice in ("720P", "maks 30fps"):
        tap(wait_for(choice, seconds=15), 1)
    screenshot("13-export-sheet")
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
