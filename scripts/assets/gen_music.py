# SPDX-License-Identifier: AGPL-3.0-or-later
# SPDX-FileCopyrightText: 2026 CipCit contributors
"""Music loops, written and played by this file. CC0-1.0.

Each style fixes what makes it that style (tempo, scale, progressions, drum
and bass patterns, instruments); each track picks a key, a progression and a
motif of its own. A track is sixteen bars in four phrases (A A' B A'), and
every note and tail wraps around the end, so it loops without a seam.
"""

from __future__ import annotations

from dataclasses import dataclass, field

import numpy as np

import dsp
from common import rng as seeded
from common import slug
from dsp import SR

SCALES = {
    "major": [0, 2, 4, 5, 7, 9, 11],
    "minor": [0, 2, 3, 5, 7, 8, 10],
    "dorian": [0, 2, 3, 5, 7, 9, 10],
    "mixolydian": [0, 2, 4, 5, 7, 9, 10],
    "phrygian": [0, 1, 3, 5, 7, 8, 10],
    "lydian": [0, 2, 4, 6, 7, 9, 11],
}
BARS = 16
STEPS = 16


def hz(note: float) -> float:
    return 440.0 * 2.0 ** ((note - 69) / 12.0)


def smooth(value: float) -> int:
    """The whole number nearest `value` with no prime factor above 5. A loop
    that long transforms quickly; the tempo moves by well under a percent."""
    def only_small(k: int) -> bool:
        for prime in (2, 3, 5):
            while k % prime == 0:
                k //= prime
        return k == 1

    start = int(round(value))
    for offset in range(start):
        for k in (start + offset, start - offset):
            if only_small(k):
                return k
    return start


@dataclass
class Style:
    name: str
    tempo: tuple[int, int]
    mode: str
    #: Chord roots as scale degrees (0 = tonic), one chord a bar.
    progressions: list[list[int]]
    titles: list[str]
    tones: int = 3
    swing: float = 0.0
    kick: str = ""
    snare: str = ""
    hat: str = ""
    perc: str = ""
    snare_kind: str = "snare"
    bass: str = ""
    bass_kind: str = "sub"
    comp: str = ""
    comp_kind: str = "ep"
    pad: str = ""
    pad_level: float = 0.5
    arp: str = ""
    arp_kind: str = "pluck"
    lead: str = "pluck"
    lead_octave: int = 1
    #: How busy the motif is: the chance a sixteenth-note slot starts a note.
    density: float = 0.3
    reverb: float = 0.18
    duck: float = 0.0
    extra: list[str] = field(default_factory=list)


STYLES = [
    Style("Lo-Fi", (72, 86), "dorian", [[0, 3, 6, 2], [1, 4, 0, 5], [0, 5, 3, 4], [3, 4, 2, 5]],
          ["Paper Lantern", "Late Bus Home", "Rain on Glass", "Second Cup"], tones=4, swing=0.2,
          kick="x......x..x.....", snare="....x.......x...", hat="x.x.x.x.x.x.x.xo",
          bass="R.....R...5.....", comp="x.........x.....", comp_kind="ep", pad="x", pad_level=0.2,
          lead="ep", density=0.22, extra=["vinyl"]),
    Style("Chill", (84, 98), "major", [[3, 4, 2, 5], [0, 2, 3, 4], [5, 3, 0, 4], [0, 5, 1, 4]],
          ["Low Tide", "Window Seat", "Slow Sunday", "Soft Focus"], tones=4, swing=0.08,
          kick="x.......x.x.....", snare="....x.......x...", hat="..x...x...x...x.", snare_kind="rim",
          bass="R.......R.....5.", pad="x", pad_level=0.55, arp="0.2.1.3.2.1.3.2.", lead="bell",
          density=0.18, reverb=0.3),
    Style("Happy", (108, 124), "major", [[0, 3, 4, 3], [0, 4, 5, 3], [0, 1, 3, 4], [3, 4, 0, 5]],
          ["Yellow Bicycle", "Picnic Run", "Lemonade Stand", "Kite Day"],
          kick="x.......x.......", snare="....x.......x...", hat="x.x.x.x.x.x.x.x.", snare_kind="clap",
          bass="R...5...R...5.8.", comp="..x...x...x...x.", comp_kind="pluck", lead="marimba", density=0.34),
    Style("Pop", (100, 118), "major", [[0, 4, 5, 3], [5, 3, 0, 4], [3, 4, 5, 0], [0, 5, 3, 4]],
          ["Neon Summer", "Call Me Later", "Open Road", "Golden Hour Drive"],
          kick="x...x...x...x...", snare="....x.......x...", hat="..x...x...x...x.", snare_kind="clap",
          bass="R.R.R.R.R.R.R.R.", comp="x..x..x...x.x...", comp_kind="piano", pad="x", pad_level=0.35,
          lead="lead", density=0.3, duck=0.25),
    Style("Corporate", (100, 114), "major", [[0, 4, 5, 3], [0, 2, 3, 4], [3, 0, 4, 5], [0, 3, 0, 4]],
          ["Clear Agenda", "Next Quarter", "Bright Office", "Steady Growth"],
          kick="x.......x.......", snare="....x.......x...", hat="..x...x...x...x.", snare_kind="clap",
          bass="R.......R...R...", comp="x.x.x.x.x.x.x.x.", comp_kind="muted", pad="x", pad_level=0.45,
          lead="glock", density=0.2, reverb=0.25),
    Style("Dance", (122, 128), "minor", [[0, 5, 2, 6], [0, 3, 5, 4], [5, 6, 0, 0], [0, 6, 5, 6]],
          ["Night Grid", "Pulse Theory", "Rooftop Signal", "After Midnight"],
          kick="x...x...x...x...", snare="....x.......x...", hat="..o...o...o...o.", perc="x.x.x.x.x.x.x.x.",
          snare_kind="clap", bass="..R...R...R...R.", bass_kind="saw", comp="x..x..x..x..x.x.",
          comp_kind="supersaw", pad="x", pad_level=0.25, lead="lead", density=0.3, duck=0.6),
    Style("Synthwave", (92, 110), "minor", [[0, 5, 6, 0], [0, 2, 5, 6], [5, 6, 0, 4], [0, 3, 5, 6]],
          ["Chrome Horizon", "Laser Coast", "Arcade Sunset", "Night Cruiser"],
          kick="x...x...x...x...", snare="....x.......x...", hat="x.x.x.x.x.x.x.x.", snare_kind="gated",
          bass="RRRRRRRRRRRRRRRR", bass_kind="saw", pad="x", pad_level=0.5, arp="0.1.2.3.2.1.0.2.",
          arp_kind="square", lead="lead", density=0.2, reverb=0.3, duck=0.3),
    Style("Trap", (132, 146), "phrygian", [[0, 0, 5, 4], [0, 1, 0, 6], [0, 5, 3, 1], [0, 0, 1, 1]],
          ["Cold Voltage", "Shadow Lane", "Iron Night", "Black Ice"],
          kick="x......x..x.....", snare="........x.......", hat="x.x.x.x.x.x.xxxx", snare_kind="clap",
          bass="R......R..R.....", bass_kind="808", pad="x", pad_level=0.25, lead="bell", density=0.24,
          reverb=0.25),
    Style("Hip Hop", (86, 96), "minor", [[0, 3, 0, 4], [0, 5, 3, 4], [3, 4, 0, 0], [0, 6, 5, 4]],
          ["Corner Store", "Stoop Talk", "Vinyl Alley", "Head Nod"], tones=4, swing=0.14,
          kick="x.x.......xx....", snare="....x.......x...", hat="x.x.x.x.x.x.x.x.",
          bass="R.R.......R..5..", comp="x......x........", comp_kind="ep", lead="pluck", density=0.22),
    Style("Funk", (100, 112), "mixolydian", [[0, 0, 3, 0], [0, 3, 0, 4], [1, 4, 0, 0], [0, 6, 3, 0]],
          ["Pocket Change", "Sidewalk Strut", "Brass Tacks", "Butter Groove"], tones=4, swing=0.1,
          kick="x..x..x...x..x..", snare="....x..x.x..x...", hat="xxxxxxoxxxxxxxox",
          bass="R..R.8..R.5..R8.", bass_kind="pick", comp="..x..x.x..x..x..", comp_kind="clav", lead="brass",
          density=0.22, reverb=0.1),
    Style("Jazz", (108, 136), "major", [[1, 4, 0, 5], [0, 5, 1, 4], [2, 5, 1, 4], [3, 2, 1, 4]],
          ["Blue Umbrella", "Night Cafe", "Walking Uptown", "Smoke Ring"], tones=5, swing=0.33,
          hat="r...r.r.r...r.r.", kick="x...............", perc="....x.......x...",
          bass="R...3...5...7...", bass_kind="upright", comp="x.....x.........", comp_kind="ep",
          lead="piano", density=0.26, reverb=0.2),
    Style("Tropical", (100, 114), "major", [[0, 4, 5, 3], [5, 3, 0, 4], [0, 3, 1, 4], [3, 0, 4, 5]],
          ["Coconut Radio", "Island Ferry", "Salt and Sun", "Mango Season"],
          kick="x...x...x...x...", snare="...x..x....x..x.", hat="x.x.x.x.x.x.x.x.", snare_kind="rim",
          bass="R..5..R.R..5..8.", comp="x..x..x.x..x..x.", comp_kind="marimba", pad="x", pad_level=0.3,
          lead="flute", density=0.26, duck=0.2),
    Style("Acoustic", (86, 108), "major", [[0, 3, 4, 0], [0, 4, 5, 3], [0, 5, 3, 4], [3, 0, 4, 4]],
          ["Porch Light", "Country Mile", "Wildflower", "Home Again"],
          kick="x.......x.......", snare="....x.......x...", perc="x.xxx.xxx.xxx.xx", snare_kind="rim",
          bass="R.......5.......", comp="x...x.x...x.x.x.", comp_kind="strum", lead="whistle", density=0.2),
    Style("Epic", (80, 96), "minor", [[0, 5, 2, 6], [0, 3, 5, 4], [5, 6, 0, 0], [0, 5, 6, 4]],
          ["Last Banner", "Rising Citadel", "Storm Front", "Hero's Return"],
          kick="x.....x.x.......", snare="............x.xx", perc="x..x..x.x..x.x.x", snare_kind="tom",
          bass="R.R.R.R.R.R.R.R.", bass_kind="saw", pad="x", pad_level=0.8, arp="0.0.2.0.1.0.2.0.",
          arp_kind="strings", lead="brass", density=0.16, reverb=0.4),
    Style("Emotional", (62, 78), "minor", [[0, 5, 2, 6], [5, 3, 0, 4], [0, 3, 6, 2], [3, 0, 4, 0]],
          ["Letters Unsent", "Empty Platform", "First Snow", "What We Kept"],
          bass="R...............", pad="x", pad_level=0.55, arp="0.1.2.1.3.1.2.1.", arp_kind="piano",
          lead="strings", density=0.14, reverb=0.4),
    Style("Ambient", (60, 70), "lydian", [[0, 1, 0, 4], [0, 4, 1, 0], [3, 0, 1, 0], [0, 2, 1, 4]],
          ["Still Water", "High Orbit", "Morning Fog", "Glass Garden"], tones=5,
          bass="R...............", pad="x", pad_level=1.0, lead="bell", density=0.07, reverb=0.55),
    Style("Suspense", (82, 100), "phrygian", [[0, 0, 1, 0], [0, 5, 0, 1], [0, 0, 6, 1], [0, 3, 1, 0]],
          ["Locked Door", "Footsteps Above", "Red String", "No Signal"],
          kick="x..x............", hat="x...x...x...x...", bass="R.R.....R.R.....", bass_kind="saw",
          pad="x", pad_level=0.7, arp="0.....1.....0...", arp_kind="pluck", lead="bell", density=0.08,
          reverb=0.45),
    Style("8-Bit", (124, 150), "major", [[0, 4, 5, 3], [0, 3, 4, 4], [5, 3, 0, 4], [0, 6, 3, 4]],
          ["Pixel Quest", "Bonus Stage", "Boss Door", "Save Point"],
          kick="x.......x.x.....", snare="....x.......x...", hat="x.x.x.x.x.x.x.x.",
          bass="R.8.R.8.R.8.R.8.", bass_kind="triangle", arp="012.012.012.012.", arp_kind="square",
          lead="chip", density=0.36, reverb=0.04),
]
TRACKS_PER_STYLE = 4


# ── instruments ─────────────────────────────────────────────────────────


def tone(kind: str, note: float, seconds: float, velocity: float = 1.0) -> np.ndarray:
    """One note of one instrument, mono, with its own release."""
    f = hz(note)
    short = {"pluck": 0.9, "muted": 0.22, "clav": 0.25, "marimba": 0.7, "glock": 1.2, "bell": 2.0,
             "strum": 1.4, "piano": 1.8}.get(kind)
    n = int((short if short is not None else seconds + 0.12) * SR)
    t = np.arange(n) / SR

    def partials(levels, decay, spread):
        out = np.zeros(n)
        for k, level in levels:
            if f * k < SR * 0.45:
                out += level * np.sin(dsp.TAU * f * k * t) * np.exp(-t * (decay + spread * (k - 1)))
        return out

    def held(x, attack, release):
        up = np.clip(t / attack, 0, 1)
        down = np.clip((n / SR - t) / release, 0, 1)
        return x * up * down

    if kind == "ep":
        mod = np.sin(dsp.TAU * f * t) * 1.3 * np.exp(-t * 4)
        out = held(np.sin(dsp.TAU * f * t + mod) * np.exp(-t * 1.6) + 0.15 * np.sin(dsp.TAU * f * 2 * t) * np.exp(-t * 3), 0.006, 0.12)
    elif kind == "piano":
        out = partials([(1, 1), (2.003, 0.45), (3.01, 0.22), (4.02, 0.12), (5.04, 0.07), (6.07, 0.04)], 2.0, 0.9)
        out = held(out, 0.004, 0.15)
    elif kind in ("pluck", "strum"):
        out = held(partials([(k, 1 / k) for k in range(1, 13)], 3.5, 1.3), 0.002, 0.05)
    elif kind == "muted":
        out = held(partials([(k, 1 / k) for k in range(1, 9)], 16, 5), 0.002, 0.03)
    elif kind == "clav":
        out = held(partials([(k, 1 / k**0.6) for k in range(1, 10, 2)] + [(2, 0.4), (4, 0.3)], 10, 1.5), 0.001, 0.03)
    elif kind == "marimba":
        out = held(partials([(1, 1), (3.93, 0.3), (9.3, 0.08)], 7, 3), 0.002, 0.05)
    elif kind == "glock":
        out = held(partials([(1, 1), (2.76, 0.35), (5.4, 0.12)], 4, 2), 0.001, 0.08)
    elif kind == "bell":
        out = held(partials([(1, 1), (2.0, 0.35), (3.01, 0.18), (4.17, 0.1), (6.8, 0.05)], 2.2, 0.7), 0.003, 0.2)
    elif kind == "lead":
        vib = f * (1 + 0.006 * np.sin(dsp.TAU * 5.5 * t) * np.clip(t * 4 - 0.5, 0, 1))
        raw = dsp.saw(vib, n) * 0.6 + dsp.square(vib * 1.004, n) * 0.4
        out = held(dsp.filt(raw, 120, min(f * 7, 9000)), 0.012, 0.09)
    elif kind == "chip":
        out = held(dsp.square(f, n, 0.25), 0.002, 0.02) * 0.6
    elif kind == "square":
        out = held(dsp.square(f, n, 0.5) * np.exp(-t * 6), 0.002, 0.02) * 0.6
    elif kind == "brass":
        raw = dsp.saw(f, n) + dsp.saw(f * 1.006, n)
        dark = dsp.filt(raw, 80, max(f * 2.5, 500))
        bright = dsp.filt(raw, 80, min(f * 8, 8000))
        open_ = np.clip(t / 0.12, 0, 1) * np.exp(-t * 0.8)
        out = held((dark * (1 - open_) + bright * open_) * 0.5, 0.05, 0.12)
    elif kind == "strings":
        out = np.zeros(n)
        for detune, rate in ((0.995, 4.8), (1.0, 5.3), (1.005, 5.9)):
            out += dsp.saw(f * detune * (1 + 0.004 * np.sin(dsp.TAU * rate * t)), n)
        out = held(dsp.filt(out, 120, min(f * 6, 6000)) / 3, min(0.18, seconds * 0.4), 0.12)
    elif kind == "supersaw":
        out = np.zeros(n)
        for detune in (0.99, 0.996, 1.0, 1.004, 1.01):
            out += dsp.saw(f * detune, n)
        out = held(dsp.filt(out, 150, 7000) / 3, 0.008, 0.06)
    elif kind == "pad":
        out = np.zeros(n)
        for detune in (0.993, 1.0, 1.007):
            out += dsp.saw(f * detune, n)
        out = held(dsp.filt(out, 100, min(max(f * 3.5, 900), 3500)) / 3, min(0.5, seconds * 0.35), 0.12)
    elif kind == "flute":
        vib = f * (1 + 0.007 * np.sin(dsp.TAU * 5 * t) * np.clip(t * 3, 0, 1))
        out = held(dsp.sine(vib, n) + 0.18 * dsp.sine(vib * 2, n) + 0.06 * dsp.sine(vib * 3, n), 0.04, 0.08)
    elif kind == "whistle":
        vib = f * 2 * (1 + 0.01 * np.sin(dsp.TAU * 5.5 * t) * np.clip(t * 3, 0, 1))
        out = held(dsp.sine(vib, n), 0.03, 0.06) * 0.7
    # ── basses ──
    elif kind == "sub":
        out = held(np.sin(dsp.TAU * f * t) + 0.2 * np.sin(dsp.TAU * f * 2 * t), 0.006, 0.05)
    elif kind == "upright":
        out = held(partials([(1, 1), (2, 0.4), (3, 0.15)], 2.5, 1.5), 0.01, 0.06)
    elif kind == "pick":
        out = held(np.tanh(1.6 * partials([(k, 1 / k) for k in range(1, 8)], 3, 2)), 0.003, 0.03)
    elif kind == "saw":
        out = held(dsp.filt(dsp.saw(f, n), 30, 900) + 0.6 * np.sin(dsp.TAU * f * t), 0.004, 0.03)
    elif kind == "triangle":
        out = held(dsp.triangle(f, n), 0.002, 0.02)
    elif kind == "808":
        glide = f * (1 + 0.6 * np.exp(-t * 35))
        out = held(np.tanh(2.2 * dsp.sine(glide, n) * np.exp(-t * 0.9)), 0.002, 0.08)
    else:
        raise ValueError(kind)
    return out * velocity


def drum(kind: str, rng: np.random.Generator) -> np.ndarray:
    def body(seconds):
        n = int(seconds * SR)
        return n, np.arange(n) / SR

    if kind == "kick":
        n, t = body(0.4)
        out = dsp.sine(48 + 110 * np.exp(-t * 32), n) * dsp.env_perc(n, 0.001, 0.36)
        out[: int(0.004 * SR)] += dsp.noise(int(0.004 * SR), rng) * 0.3
    elif kind == "snare":
        n, t = body(0.25)
        out = dsp.filt(dsp.noise(n, rng), 1200, 9000) * dsp.env_perc(n, 0.001, 0.2)
        out += 0.6 * dsp.sine(185, n) * dsp.env_perc(n, 0.001, 0.09)
    elif kind == "gated":
        n, t = body(0.3)
        out = dsp.filt(dsp.noise(n, rng), 700, 8000) * np.where(t < 0.2, 1.0 - t * 1.5, 0.0)
        out += 0.7 * dsp.sine(170, n) * dsp.env_perc(n, 0.001, 0.12)
    elif kind == "clap":
        n, t = body(0.25)
        env = sum(np.where(t >= d, np.exp(-(t - d) * 90), 0.0) for d in (0.0, 0.011, 0.022))
        env = env + np.where(t >= 0.03, np.exp(-(t - 0.03) * 22), 0.0)
        out = dsp.filt(dsp.noise(n, rng), 900, 6500) * env * 0.6
    elif kind == "rim":
        n, t = body(0.08)
        out = (dsp.sine(1700, n) + 0.5 * dsp.sine(420, n)) * dsp.env_perc(n, 0.0005, 0.035) * 0.7
    elif kind == "tom":
        n, t = body(0.7)
        out = dsp.sine(70 + 45 * np.exp(-t * 14), n) * dsp.env_perc(n, 0.002, 0.6)
        out += dsp.filt(dsp.noise(n, rng), 100, 900) * dsp.env_perc(n, 0.001, 0.15) * 0.5
    elif kind == "hat":
        n, t = body(0.07)
        out = dsp.filt(dsp.noise(n, rng), 7000) * dsp.env_perc(n, 0.0005, 0.045) * 0.45
    elif kind == "open":
        n, t = body(0.3)
        out = dsp.filt(dsp.noise(n, rng), 6000) * dsp.env_perc(n, 0.001, 0.26) * 0.4
    elif kind == "ride":
        n, t = body(0.6)
        out = dsp.filt(dsp.noise(n, rng), 5000) * dsp.env_perc(n, 0.001, 0.5) * 0.22
        out += (dsp.sine(3300, n) + dsp.sine(4700, n)) * dsp.env_perc(n, 0.001, 0.4) * 0.05
    else:  # shaker
        n, t = body(0.09)
        out = dsp.filt(dsp.noise(n, rng), 4500, 11000) * dsp.env_points(n, [(0, 0), (0.35, 1), (1, 0)]) * 0.3
    return out


# ── the track ───────────────────────────────────────────────────────────


class Loop:
    """A stereo buffer a whole number of bars long, in which everything wraps."""

    def __init__(self, length: int):
        self.n = length
        self.buses: dict[str, np.ndarray] = {}

    def add(self, bus: str, at: float, mono: np.ndarray, gain: float = 1.0, pan: float = 0.0) -> None:
        buffer = self.buses.setdefault(bus, np.zeros((2, self.n)))
        piece = dsp.stereo(mono[: self.n], pan) * gain
        start = int(at) % self.n
        first = min(piece.shape[1], self.n - start)
        buffer[:, start : start + first] += piece[:, :first]
        if first < piece.shape[1]:
            buffer[:, : piece.shape[1] - first] += piece[:, first:]


def chord_tones(scale: list[int], degree: int, count: int) -> list[int]:
    """Semitones above the tonic of the chord built in thirds on `degree`."""
    return [scale[(degree + 2 * i) % 7] + 12 * ((degree + 2 * i) // 7) for i in range(count)]


def voiced(root: int, tones: list[int], centre: float) -> list[int]:
    """The chord's notes, each in the octave nearest `centre`."""
    notes = []
    for semitone in tones:
        note = root + semitone
        note += 12 * round((centre - note) / 12)
        notes.append(int(note))
    return sorted(notes)


def motif(rng: np.random.Generator, density: float) -> list[tuple[int, int, int]]:
    """Two bars as (step, length in steps, contour), contour in scale steps
    from the chord's root."""
    notes = []
    step = 0
    contour = int(rng.choice([0, 2, 4]))
    while step < 2 * STEPS:
        strong = step % 4 == 0
        chance = density * (1.9 if strong else 1.0 if step % 2 == 0 else 0.35)
        if rng.random() < chance or (step == 0):
            length = int(rng.choice([2, 2, 3, 4, 4, 6, 8]))
            length = min(length, 2 * STEPS - step)
            contour += int(rng.choice([-2, -1, -1, 0, 1, 1, 2, 4]))
            if contour > 7:
                contour -= 5
            if contour < -2:
                contour += 4
            notes.append((step, length, contour))
            step += length
        else:
            step += 1
    return notes


def specs() -> list[dict]:
    out = []
    for style in STYLES:
        for index, title in enumerate(style.titles[:TRACKS_PER_STYLE]):
            out.append({
                "id": f"music-{slug(style.name)}-{slug(title)}",
                "name": f"{style.name} - {title}",
                "category": "Music",
                "style": style,
                "index": index,
            })
    return out


def render(spec: dict) -> np.ndarray:
    style: Style = spec["style"]
    index: int = spec["index"]
    rng = seeded("music", spec["id"])
    scale = SCALES[style.mode]
    tempo = int(rng.integers(style.tempo[0], style.tempo[1] + 1))
    root = 48 + int(rng.integers(0, 12))
    progression = style.progressions[index % len(style.progressions)]
    step = smooth(SR * 60 / tempo / 4)
    bar = step * STEPS
    loop = Loop(bar * BARS)

    def at(bar_index: int, position: int) -> int:
        late = int(step * style.swing) if position % 2 == 1 else 0
        if style.swing and position % 4 == 2:
            late = int(step * style.swing)
        return bar_index * bar + position * step + late

    def seconds(steps: float) -> float:
        return steps * step / SR

    kit: dict[str, np.ndarray] = {}

    def hit(name: str) -> np.ndarray:
        if name not in kit:
            kit[name] = drum(name, rng)
        return kit[name]

    lead_motifs = {"A": motif(rng, style.density), "B": motif(rng, min(style.density * 1.3, 0.6))}
    previous_centre = 60.0
    cache: dict[tuple, np.ndarray] = {}

    def note(kind: str, pitch: int, length: float) -> np.ndarray:
        key = (kind, pitch, round(length, 4))
        if key not in cache:
            cache[key] = tone(kind, pitch, length)
        return cache[key]

    for b in range(BARS):
        phrase = b // 4
        degree = progression[b % 4]
        tones = chord_tones(scale, degree, style.tones)
        chord = voiced(root, tones, previous_centre * 0.4 + 62 * 0.6)
        previous_centre = float(np.mean(chord))
        low = root + tones[0]
        while low > 45:
            low -= 12
        while low < 33:
            low += 12
        # The last bar of the second and fourth phrase turns round.
        turn = b % 8 == 7
        breakdown = phrase == 2 and style.kick.count("x") >= 4

        # drums
        for pattern, name, gain, pan in (
            (style.kick, "kick", 0.95, 0.0),
            (style.snare, style.snare_kind, 0.6, 0.02),
            (style.hat, "hat", 0.55, 0.22),
            (style.perc, "shaker", 0.55, -0.28),
        ):
            if not pattern:
                continue
            for position, mark in enumerate(pattern):
                if mark == ".":
                    continue
                voice = {"o": "open", "r": "ride"}.get(mark, name)
                level = gain * (1.0 if position % 4 == 0 else 0.78) * float(rng.uniform(0.9, 1.05))
                if breakdown and voice == "kick" and position % 8:
                    continue
                loop.add("drums", at(b, position), hit(voice), level, pan)
        if turn and style.kick:
            for k, position in enumerate((12, 13, 14, 15)):
                loop.add("drums", at(b, position), hit(style.snare_kind), 0.25 + 0.09 * k, 0.05)

        # bass
        for position, mark in enumerate(style.bass):
            if mark == ".":
                continue
            following = next((p for p in range(position + 1, STEPS) if style.bass[p] != "."), STEPS)
            offset = {"R": 0, "8": 12, "5": tones[2] - tones[0] if len(tones) > 2 else 7,
                      "3": tones[1] - tones[0], "7": tones[3] - tones[0] if len(tones) > 3 else 10}[mark]
            length = seconds(following - position) * (0.95 if style.bass_kind != "808" else 1.0)
            loop.add("bass", at(b, position), note(style.bass_kind, low + offset, length), 0.55)

        # chords played in rhythm
        for position, mark in enumerate(style.comp):
            if mark == ".":
                continue
            following = next((p for p in range(position + 1, STEPS) if style.comp[p] != "."), STEPS)
            length = seconds(following - position) * 0.9
            kind = "pluck" if style.comp_kind == "strum" else style.comp_kind
            order = chord if position % 8 < 4 else chord[::-1]
            for k, pitch in enumerate(order):
                delay = k * int(0.012 * SR) if style.comp_kind == "strum" else 0
                pan = (k / max(len(chord) - 1, 1) - 0.5) * 0.6
                loop.add("chords", at(b, position) + delay, note(kind, pitch, length), 0.2, pan)

        # held chords
        if style.pad:
            for k, pitch in enumerate(chord):
                pan = (-0.7, 0.7, -0.35, 0.35, 0.0)[k % 5]
                loop.add("pad", at(b, 0), note("pad", pitch, seconds(STEPS)), 0.2 * style.pad_level, pan)

        # arpeggio
        if style.arp:
            for position, mark in enumerate(style.arp):
                if mark == ".":
                    continue
                pitch = chord[int(mark) % len(chord)] + (12 if style.arp_kind in ("square", "pluck") else 0)
                loop.add("arp", at(b, position), note(style.arp_kind, pitch, seconds(2) * 0.9), 0.16,
                         0.35 if position % 4 < 2 else -0.35)

        # melody: the phrase's motif, placed on this bar's chord
        name = "B" if phrase == 2 else "A"
        half = b % 2
        for position, length, contour in lead_motifs[name]:
            if position // STEPS != half:
                continue
            local = position % STEPS
            # The first phrase leaves its second half to the backing.
            if phrase == 0 and b % 4 >= 2 and style.density > 0.15:
                continue
            shape = contour
            if local % 4 == 0 or length >= 4:
                shape = min((0, 2, 4, 7, -3), key=lambda c: abs(c - contour))
            if turn and position % STEPS >= 8:
                shape = 0 if phrase == 3 else 4
            which = degree + shape
            pitch = root + scale[which % 7] + 12 * (which // 7) + 12 * style.lead_octave
            while pitch > 84:
                pitch -= 12
            loop.add("lead", at(b, local), note(style.lead, pitch, seconds(length) * 0.92), 0.26, -0.08)

    buses = loop.buses
    n = loop.n
    if "vinyl" in style.extra:
        crackle = np.zeros(n)
        for place in rng.integers(0, n - 200, int(n / SR * 9)):
            size = int(rng.integers(20, 160))
            crackle[place : place + size] += rng.standard_normal(size) * np.exp(-np.linspace(0, 7, size)) * rng.random()
        hiss = dsp.filt(dsp.noise(n, rng, "pink"), 500, 7000) * 0.012
        buses["vinyl"] = np.stack((crackle * 0.05 + hiss, np.roll(crackle, 311) * 0.05 + hiss))

    mix = np.zeros((2, n))
    wet = np.zeros((2, n))
    pumping = np.ones(n)
    if style.duck and style.kick:
        beat = step * 4
        phase = (np.arange(n) % beat) / beat
        pumping = 1.0 - style.duck * np.exp(-phase * 6)
    for name, buffer in buses.items():
        if style.name == "Lo-Fi" and name in ("chords", "lead", "pad", "drums"):
            top = 4200 if name != "drums" else 6500
            buffer = np.stack([dsp.filt(channel, 0, top, 3) for channel in buffer])
        if name == "pad":
            buffer = np.stack([dsp.filt(channel, 180, 0) for channel in buffer])
        if name in ("pad", "chords", "arp", "bass"):
            buffer = buffer * pumping
        mix += buffer
        if name in ("lead", "chords", "arp", "pad"):
            wet += buffer
        elif name == "drums":
            wet += buffer * 0.2
    if style.reverb:
        for channel in range(2):
            tail = dsp.reverb(wet[channel], seeded("music", spec["id"], "room", channel), 2.2, 1.0, 6000, circular=True)
            mix[channel] += (tail - wet[channel] * 0.5) * style.reverb
    mix = np.stack([dsp.filt(channel, 28, 16000, 2) for channel in mix])
    level = np.sqrt(np.mean(mix**2)) or 1.0
    mix = np.tanh(mix * (0.17 / level))
    peak = np.max(np.abs(mix)) or 1.0
    return mix * min(0.89 / peak, 1.25)
