#!/usr/bin/env python3
"""Starts the built CipCit window on macOS and photographs it.

    python3 scripts/ci/cipcit_macos_shot.py APP PROJECT OUTDIR

The start screen, the editor on a project, and both again in the phone
layout. Fails when --version or --smoke fails, a window does not appear, the
picture is blank, or the process dies. Needs Xcode's swiftc and Pillow.
"""
import os
import subprocess
import sys
import tempfile
import time

from cipcit_common import Report, colours, run

# Which window belongs to a process: CoreGraphics says, without the screen
# recording or accessibility permissions that window titles would need.
FINDER = r'''
import CoreGraphics
import Foundation
let pid = Int32(CommandLine.arguments[1])!
let list = CGWindowListCopyWindowInfo([.optionOnScreenOnly, .excludeDesktopElements], kCGNullWindowID) as? [[String: Any]] ?? []
var best = (id: 0, x: 0.0, y: 0.0, w: 0.0, h: 0.0)
for window in list where (window[kCGWindowOwnerPID as String] as? NSNumber)?.int32Value == pid {
    let box = window[kCGWindowBounds as String] as? [String: Any] ?? [:]
    func number(_ key: String) -> Double { (box[key] as? NSNumber)?.doubleValue ?? 0 }
    if number("Width") * number("Height") > best.w * best.h {
        best = ((window[kCGWindowNumber as String] as? NSNumber)?.intValue ?? 0,
                number("X"), number("Y"), number("Width"), number("Height"))
    }
}
if best.id == 0 || best.w < 100 || best.h < 100 { exit(1) }
print(best.id, best.x, best.y, best.w, best.h, Double(CGDisplayBounds(CGMainDisplayID()).width))
'''

report = Report("CipCit on macOS")
app, project, out = os.path.abspath(sys.argv[1]), os.path.abspath(sys.argv[2]), sys.argv[3]
os.makedirs(out, exist_ok=True)


def window_of(finder, proc):
    deadline = time.time() + 90
    while time.time() < deadline:
        if proc.poll() is not None:
            raise RuntimeError(f"the app exited with {proc.returncode} before showing a window")
        found = subprocess.run([finder, str(proc.pid)], capture_output=True, text=True, timeout=60)
        if found.returncode == 0:
            return [float(value) for value in found.stdout.split()]
        time.sleep(2)
    raise RuntimeError("no window within 90 s")


def capture(window, path):
    from PIL import Image

    number, x, y, width, height, display = window
    direct = subprocess.run(["screencapture", "-x", "-o", f"-l{int(number)}", path], timeout=60)
    if direct.returncode == 0 and os.path.isfile(path) and colours(path) > 20:
        return "window capture"
    run(["screencapture", "-x", path], timeout=60)
    screen = Image.open(path)
    scale = screen.width / display
    screen.crop((int(max(x, 0) * scale), int(max(y, 0) * scale),
                 int((x + width) * scale), int((y + height) * scale))).save(path)
    print("::warning::window capture gave nothing; the picture is the window's place cut from the screen")
    return "cut from a screen capture"


def show(finder, name, args, phone):
    env = dict(os.environ, HOME=tempfile.mkdtemp(prefix="cipcit-home-"))
    if phone:
        env.update(CIPCIT_PHONE="1", CONCAT_PHONE="1")
    log_path = os.path.join(out, f"{name}.log")
    def start():
        with open(log_path, "wb") as log:
            return subprocess.Popen([app, *args], stdout=log, stderr=subprocess.STDOUT, env=env)

    proc = start()
    with report.step(f"{name} is drawn"):
        try:
            try:
                window_of(finder, proc)
            except RuntimeError:
                # Seen on the runners: the event loop ends cleanly before the first
                # window. Said out loud and tried once more, never passed over.
                if proc.poll() != 0:
                    raise
                print(f"::warning::{name}: the app left with 0 before showing a window; trying once more")
                report.note(f"{name}: the first start left with 0 before showing a window")
                time.sleep(10)
                proc = start()
                window_of(finder, proc)
            time.sleep(20)
            if proc.poll() is not None:
                raise RuntimeError(f"the app died with {proc.returncode}")
            path = os.path.join(out, f"{name}.png")
            how = capture(window_of(finder, proc), path)
            if colours(path) <= 20:
                raise RuntimeError(f"the picture is blank ({how})")
            report.note(f"{name}: {how}, {colours(path)} colours")
        finally:
            if proc.poll() is None:
                proc.terminate()
                try:
                    proc.wait(timeout=30)
                except subprocess.TimeoutExpired:
                    proc.kill()
    with open(log_path, encoding="utf-8", errors="replace") as log:
        panics = [line.strip() for line in log if "panicked at" in line]
    report.check(f"{name}: no panic in the log", not panics, panics[0] if panics else "")


for flag in ("--version", "--smoke"):
    with report.step(f"cipcit {flag}"):
        done = subprocess.run([app, flag], capture_output=True, text=True, timeout=300,
                              env=dict(os.environ, HOME=tempfile.mkdtemp(prefix="cipcit-home-")))
        with open(os.path.join(out, f"{flag[2:]}.log"), "w", encoding="utf-8") as log:
            log.write(done.stdout + done.stderr)
        if done.returncode != 0:
            raise RuntimeError(f"exit {done.returncode}: {(done.stdout + done.stderr)[-400:]}")

with report.step("the window finder compiles"):
    folder = tempfile.mkdtemp()
    with open(os.path.join(folder, "winid.swift"), "w", encoding="utf-8") as handle:
        handle.write(FINDER)
    finder = os.path.join(folder, "winid")
    run(["swiftc", "-o", finder, os.path.join(folder, "winid.swift")], timeout=600)
    for name, args, phone in (("start-screen", [], False), ("editor", ["--project", project], False),
                              ("phone-start-screen", [], True), ("phone-editor", ["--project", project], True)):
        show(finder, name, args, phone)

sys.exit(report.finish())
