#!/usr/bin/env bash
# Cargo's runner for aarch64-apple-ios-sim: runs a built binary inside the
# booted simulator CIPCIT_SIM names. Only what starts with SIMCTL_CHILD_
# reaches the program's environment. See sim-test.sh.
exec xcrun simctl spawn "${CIPCIT_SIM:?the UDID of a booted simulator}" "$@"
