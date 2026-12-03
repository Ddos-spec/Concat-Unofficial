#!/usr/bin/env python3
"""Create a synthetic beat-marker project or inspect a timeline screenshot.

The markers are fixture data; actual beat detection is independently checked
by concat-host's 120 BPM WAV -> project JSON integration test.
"""
import argparse
import json
import math
import struct
import subprocess
import wave
from pathlib import Path


def create(cli, location):
    location = Path(location).resolve()
    location.mkdir(parents=True, exist_ok=True)
    audio = location / 'beat-proof.wav'
    with wave.open(str(audio), 'wb') as out:
        out.setnchannels(1); out.setsampwidth(2); out.setframerate(16000)
        frames = bytearray()
        for i in range(64000):
            phase = i % 8000
            value = int(22000 * math.sin(2 * math.pi * 110 * i / 16000)) if phase < 320 else 0
            frames.extend(struct.pack('<h', value))
        out.writeframes(frames)
    project = location / 'beat-proof'
    proc = subprocess.Popen([cli, 'api'], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, bufsize=1)
    def call(obj):
        proc.stdin.write(json.dumps(obj) + '\n'); proc.stdin.flush()
        line = proc.stdout.readline()
        if not line: raise RuntimeError('Concat API exited without response')
        response = json.loads(line)
        if response.get('error'): raise RuntimeError(str(response['error']))
        return response.get('result', {})
    try:
        call({'method':'project.create', 'location':str(location), 'name':'beat-proof'})
        call({'method':'media.import', 'path':str(project), 'file':str(audio)})
        result = call({'method':'edit.apply', 'path':str(project), 'command':{'op':'addClipAtFirstFree', 'mediaId':'m1', 'start':0}})
        clip = result.get('createdId')
        if not clip: raise RuntimeError('missing created clip id')
        markers = [{'sourceSeconds':i * 0.5, 'strength':1.0, 'primary':True} for i in range(1, 8)]
        call({'method':'edit.apply','path':str(project),'command':{'op':'updateClip','clipId':clip,'patch':{'beatMarkers':markers}}})
        call({'method':'project.save','path':str(project)})
        print(f'created {project} with {len(markers)} synthetic markers')
    finally:
        proc.stdin.close()
        if proc.wait(timeout=30): raise RuntimeError('Concat API failed')


def check(path):
    from PIL import Image
    image = Image.open(path).convert('RGB')
    width, height = image.size
    # Amber diamonds belong to timeline clip bodies, below the transport.
    mask = set()
    for y in range(height * 2 // 3, height):
        for x in range(width // 10, width * 3 // 4):
            r, g, b = image.getpixel((x, y))
            if r >= 230 and 170 <= g <= 235 and b <= 70:
                mask.add((x, y))
    components = []
    while mask:
        start = mask.pop(); stack = [start]; component = [start]
        while stack:
            x, y = stack.pop()
            for dx in (-1, 0, 1):
                for dy in (-1, 0, 1):
                    p = (x + dx, y + dy)
                    if p in mask: mask.remove(p); stack.append(p); component.append(p)
        if 5 <= len(component) <= 100:
            components.append((min(p[0] for p in component), min(p[1] for p in component), len(component)))
    print('amber marker-sized components:', components)
    if len(components) < 4:
        raise SystemExit('insufficient visible beat-marker components')


parser = argparse.ArgumentParser(description=__doc__)
sub = parser.add_subparsers(dest='mode', required=True)
a = sub.add_parser('create'); a.add_argument('cli'); a.add_argument('location')
b = sub.add_parser('check'); b.add_argument('screenshot')
args = parser.parse_args()
if args.mode == 'create': create(args.cli, args.location)
else: check(args.screenshot)
