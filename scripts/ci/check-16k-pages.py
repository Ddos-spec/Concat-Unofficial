#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-or-later
# SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors
"""Check ELF LOAD segments for 16 KiB Android page support in an APK."""
import argparse
import struct
import sys
import zipfile

PAGE = 16384
ABIS = {"arm64-v8a", "x86_64"}


def load_alignment(elf: bytes) -> int:
    if len(elf) < 64 or elf[:6] != b"\x7fELF\x02\x01":
        raise ValueError("not a little-endian 64-bit ELF")
    phoff = struct.unpack_from("<Q", elf, 0x20)[0]
    phentsize, phnum = struct.unpack_from("<HH", elf, 0x36)
    if phentsize < 56 or phoff + phentsize * phnum > len(elf):
        raise ValueError("invalid program header table")
    aligns = []
    for i in range(phnum):
        pos = phoff + i * phentsize
        if struct.unpack_from("<I", elf, pos)[0] != 1:
            continue
        offset, vaddr = struct.unpack_from("<QQ", elf, pos + 8)
        align = struct.unpack_from("<Q", elf, pos + 48)[0]
        if (offset - vaddr) % PAGE:
            raise ValueError("LOAD offset and virtual address are not congruent at 16 KiB")
        aligns.append(align)
    if not aligns:
        raise ValueError("no LOAD segments")
    return min(aligns)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk")
    args = parser.parse_args()
    bad = checked = 0
    try:
        with zipfile.ZipFile(args.apk) as apk:
            for name in apk.namelist():
                parts = name.split("/")
                if len(parts) != 3 or parts[0] != "lib" or parts[1] not in ABIS or not name.endswith(".so"):
                    continue
                checked += 1
                try:
                    align = load_alignment(apk.read(name))
                    if align < PAGE or align % PAGE:
                        raise ValueError(f"LOAD alignment is {align}")
                    print(f"ok  {align:>6}  {name}")
                except (ValueError, struct.error) as exc:
                    bad += 1
                    print(f"BAD {name}: {exc}", file=sys.stderr)
    except (OSError, zipfile.BadZipFile) as exc:
        print(f"BAD APK: {exc}", file=sys.stderr)
        return 1
    if not checked:
        print("BAD APK: no arm64-v8a or x86_64 native libraries found", file=sys.stderr)
        return 1
    print(f"Checked {checked} native libraries; {bad} failed")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
