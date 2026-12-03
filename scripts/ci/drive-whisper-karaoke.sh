#!/usr/bin/env bash
# Exercise Karaoke on a project produced by make-whisper-karaoke-project.py.
# Usage: drive-whisper-karaoke.sh CONCAT PROJECT OUTDIR WHISPER_LOG
# The 1600x900 fixture geometry is shared with drive-editor.sh. Screenshots,
# editor log and the saved document are retained; a coordinate miss must fail
# the subsequent saved-clip check instead of being called a pass.
set -euo pipefail
concat=$1
project=$2
out=$3
log=$4
here=$(cd "$(dirname "$0")" && pwd)
mkdir -p "$out"
xvfb-run -a -s '-screen 0 1600x900x24' bash -c '
  set -euo pipefail
  concat=$1; project=$2; out=$3
  "$concat" --project "$project" > "$out/whisper-karaoke-editor.log" 2>&1 &
  pid=$!
  trap "kill $pid 2>/dev/null || true" EXIT
  sleep 30
  kill -0 "$pid"
  import -window root "$out/whisper-karaoke-before.png"
  xdotool mousemove 205 761 click 3
  sleep 2
  import -window root "$out/whisper-karaoke-menu.png"
  xdotool mousemove 295 707 click 1
  sleep 4
  import -window root "$out/whisper-karaoke-after.png"
  xdotool key ctrl+s
  sleep 4
  kill -0 "$pid"
' _ "$concat" "$project" "$out"
grep -F 'clip menu: karaoke' "$out/whisper-karaoke-editor.log"
python3 "$here/check-karaoke.py" "$project" --whisper-log "$log" | tee "$out/whisper-karaoke-check.txt"
