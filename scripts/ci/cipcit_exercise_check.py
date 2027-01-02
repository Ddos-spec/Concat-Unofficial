#!/usr/bin/env python3
"""Holds the results of `cipcit --exercise DIR` (DIR/results.txt) to account.

    python3 scripts/ci/cipcit_exercise_check.py results.txt

Fails unless the script reached its tally, no check failed, and nothing was
skipped but what a machine without a sound device cannot show. A check
skipped as "blocked" lacked what another check makes: it is let through only
beside the failure that explains it. The checks,
and the parity items each one proves, are in
src/crates/concat/src/exercise.rs.
"""
import os
import re
import sys

# pv-play needs a sound device: the transport's clock is the device's own.
MAY_SKIP = {"pv-play"}


def main(path):
    try:
        with open(path, encoding="utf-8", errors="replace") as file:
            lines = file.read().splitlines()
    except OSError as error:
        sys.exit(f"::error::the script left no results: {error}")
    for line in lines:
        print(line)

    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as file:
            file.write("The app's own actions, checked\n\n```\n")
            file.write("\n".join(lines) + "\n```\n")

    problems = [line for line in lines if line.startswith("FAIL ")]
    failed = bool(problems)
    for line in lines:
        if line.startswith("skip "):
            if failed and ": blocked: " in line:
                continue
            found = re.search(r"\[([^\]]*)\]", line)
            ids = set(found.group(1).split()) if found else set()
            if not ids or not ids <= MAY_SKIP:
                problems.append(line)
    if not lines or not lines[-1].startswith("done: "):
        # A check that took the app down, or hung it, is the one after the
        # last line written.
        after = lines[-1] if lines else "the start"
        problems.append(f"the script stopped before its tally, after: {after}")
    for problem in problems:
        print(f"::error::{problem}")
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    main(sys.argv[1])
