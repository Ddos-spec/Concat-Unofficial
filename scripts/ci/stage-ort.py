#!/usr/bin/env python3
"""Stage only the shared runtime from a verified, platform-specific wheel."""
import pathlib
import re
import shutil
import sys
import zipfile

name, archive, directory = sys.argv[1:]
dest = pathlib.Path(directory)
dest.mkdir(parents=True, exist_ok=True)
with zipfile.ZipFile(archive) as wheel:
    if name.startswith('onnxruntime-linux-'):
        pattern = r'onnxruntime/capi/libonnxruntime\.so\.1\.28\.0'
    elif name.startswith('onnxruntime-win-'):
        pattern = r'onnxruntime/capi/onnxruntime(?:_providers_shared)?\.dll'
    elif name == 'onnxruntime-osx-x86_64':
        pattern = r'onnxruntime/capi/libonnxruntime\.1\.23\.2\.dylib'
    elif name == 'onnxruntime-osx-arm64':
        pattern = r'onnxruntime/capi/libonnxruntime\.1\.28\.0\.dylib'
    else:
        raise SystemExit(f'Unsupported runtime: {name}')
    entries = [entry for entry in wheel.namelist() if re.fullmatch(pattern, entry)]
    required = 2 if name.startswith('onnxruntime-win-') else 1
    if len(entries) != required:
        raise SystemExit(f'{name}: expected {required} runtime files, found {entries}')
    for entry in entries:
        with wheel.open(entry) as src, (dest / pathlib.PurePosixPath(entry).name).open('wb') as dst:
            shutil.copyfileobj(src, dst)
    if name.startswith('onnxruntime-linux-'):
        for alias in ('libonnxruntime.so', 'libonnxruntime.so.1'):
            link = dest / alias
            link.unlink(missing_ok=True)
            link.symlink_to('libonnxruntime.so.1.28.0')
