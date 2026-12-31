#!/usr/bin/env bash
# Runs the engine's device tests (src/crates/concat-host/tests/device.rs) on
# an iOS Simulator: every picture package drawn on its GPU, and a timeline
# exported through VideoToolbox and read back. The app's screenshots say it
# starts; this says its engine works there.
#
#   scripts/ci/sim-test.sh
#
# Takes the same environment the simulator build took (FFMPEG_DIR and the
# rest), so that cargo reuses what that build compiled, and CIPCIT_PACK
# when the asset pack's packages are to be drawn too. On a Mac with Xcode.
set -euo pipefail

root=$(cd "$(dirname "$0")/../.." && pwd)

udid=$(xcrun simctl list -j devices available | python3 -I -c '
import json, sys
found = json.load(sys.stdin)["devices"]
runtimes = [name for name, devices in found.items() if ".iOS-" in name and devices]
if not runtimes:
    sys.exit("no iOS simulator is installed")
newest = max(runtimes, key=lambda name: [int(part) for part in name.rsplit(".iOS-", 1)[1].split("-")])
phones = [d["udid"] for d in found[newest] if d["name"].startswith("iPhone")]
if not phones:
    sys.exit("no iPhone on " + newest)
print(phones[0])
')
booted=0
if ! xcrun simctl list devices | grep -F "$udid" | grep -q '(Booted)'; then
  xcrun simctl boot "$udid"
  booted=1
fi
trap '[ "$booted" = 0 ] || xcrun simctl shutdown "$udid" >/dev/null 2>&1 || true' EXIT
perl -e 'alarm 600; exec @ARGV or die "exec: $!"' xcrun simctl bootstatus "$udid" -b >/dev/null

export CIPCIT_SIM=$udid
export CARGO_TARGET_AARCH64_APPLE_IOS_SIM_RUNNER="bash $root/scripts/ci/sim-run.sh"
export SIMCTL_CHILD_CONCAT_REQUIRE_GPU=1
export SIMCTL_CHILD_TMPDIR=${TMPDIR:-/tmp}
if [ -n "${CIPCIT_PACK:-}" ]; then export SIMCTL_CHILD_CIPCIT_PACK=$CIPCIT_PACK; fi

cd "$root/src"
# concat is named beside concat-host so that the dependencies resolve with
# the features the app's build gave them, and are not compiled again.
cargo test --release --target aarch64-apple-ios-sim \
  -p concat -p concat-host --features concat-host/gpu --test device \
  -- --test-threads=1 --nocapture
