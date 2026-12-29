#!/usr/bin/env bash
# Writes every CipCit icon: the desktop PNGs and .ico, the iOS set and both
# Android apps' launchers. The shapes live in generate_cipcit_icons.py.
# Needs Python 3 with Pillow.
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
exec "${PYTHON:-python3}" "$REPO_ROOT/generate_cipcit_icons.py" "$@"
