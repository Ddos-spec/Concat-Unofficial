#!/usr/bin/env python3
"""The project the desktop screenshots open: media made by ffmpeg, then
make-demo-project.py on it.

    cipcit_demo.py CLI OUTDIR [FFMPEG]

Writes OUTDIR/demo.
"""
import os
import shutil
import subprocess
import sys


def main():
    cli, out = os.path.abspath(sys.argv[1]), os.path.abspath(sys.argv[2])
    ffmpeg = sys.argv[3] if len(sys.argv) > 3 else "ffmpeg"
    os.makedirs(out, exist_ok=True)
    shots, moving = os.path.join(out, "shots.mp4"), os.path.join(out, "moving.mp4")
    subprocess.run([ffmpeg, "-v", "error", "-y",
                    "-f", "lavfi", "-i", "color=c=red:s=320x180:r=30:d=2",
                    "-f", "lavfi", "-i", "color=c=green:s=320x180:r=30:d=2",
                    "-f", "lavfi", "-i", "color=c=blue:s=320x180:r=30:d=2",
                    "-filter_complex", "[0][1][2]concat=n=3:v=1:a=0", shots], check=True, timeout=300)
    subprocess.run([ffmpeg, "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc2=s=320x180:r=30:d=3",
                    "-vf", "scale=640:360,crop=320:180:'t*60':90", moving], check=True, timeout=300)
    shutil.rmtree(os.path.join(out, "demo"), ignore_errors=True)
    maker = os.path.join(os.path.dirname(os.path.abspath(__file__)), "make-demo-project.py")
    subprocess.run([sys.executable, maker, cli, out, shots, moving], check=True, timeout=600)
    if not os.path.isdir(os.path.join(out, "demo")):
        sys.exit(f"::error::no project at {out}/demo")


if __name__ == "__main__":
    main()
