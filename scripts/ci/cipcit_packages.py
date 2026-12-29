#!/usr/bin/env python3
"""Names the cargo packages that build the `cipcit` and `cipcit-cli` binaries.

    cipcit_packages.py

Run from the repository root. Writes app=<package> and cli=<package> to
GITHUB_OUTPUT, so the workflow holds no crate name of its own, and fails
where either binary is built by no package or by more than one.
"""
import json
import os
import subprocess
import sys


def main():
    meta = json.loads(subprocess.run(
        ["cargo", "metadata", "--no-deps", "--format-version", "1", "--manifest-path", "src/Cargo.toml"],
        check=True, capture_output=True, text=True).stdout)
    bins = {}
    for package in meta["packages"]:
        for target in package["targets"]:
            if "bin" in target["kind"]:
                bins.setdefault(target["name"], []).append(package["name"])
    lines = []
    for binary, key in (("cipcit", "app"), ("cipcit-cli", "cli")):
        owners = bins.get(binary, [])
        if len(owners) != 1:
            print(f"::error::the binary {binary!r} is built by {owners or 'no package'}; "
                  f"binaries in the workspace: {', '.join(sorted(bins))}")
            return 1
        lines.append(f"{key}={owners[0]}")
    print("\n".join(lines))
    output = os.environ.get("GITHUB_OUTPUT")
    if output:
        with open(output, "a", encoding="utf-8") as out:
            out.write("\n".join(lines) + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
