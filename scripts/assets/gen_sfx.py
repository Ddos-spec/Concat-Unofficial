# SPDX-License-Identifier: AGPL-3.0-or-later
# SPDX-FileCopyrightText: 2026 CipCit contributors
"""Sound effects, synthesised from nothing but maths. CC0-1.0.

Each family is a list of named recipes times a list of characters (the sizes,
speeds or pitches that make one recipe audibly another), so every entry is a
different sound rather than one sound with a number after it.
"""

from __future__ import annotations

import numpy as np

import dsp
from common import rng as seeded
from common import slug
from dsp import SR, TAU

MIDI_A4 = 69


def hz(note: float) -> float:
    return 440.0 * 2.0 ** ((note - MIDI_A4) / 12.0)


def secs(seconds: float) -> int:
    return int(seconds * SR)


def place(out: np.ndarray, at: float, piece: np.ndarray, gain: float = 1.0) -> None:
    start = secs(at)
    end = min(start + len(piece), len(out))
    if end > start:
        out[start:end] += piece[: end - start] * gain


def bell(freq: float, seconds: float, partials=((1.0, 1.0), (2.76, 0.45), (5.4, 0.2))) -> np.ndarray:
    n = secs(seconds)
    out = np.zeros(n)
    for ratio, level in partials:
        if freq * ratio < SR * 0.45:
            out += level * dsp.sine(freq * ratio, n) * dsp.env_perc(n, 0.002, seconds / (ratio**0.6))
    return out


# ── whoosh ──────────────────────────────────────────────────────────────

WHOOSH_SHAPES = {
    "Air Pass": ((0, 300), (0.55, 2600), (1, 500)),
    "Swipe Up": ((0, 250), (0.8, 4200), (1, 5200)),
    "Swipe Down": ((0, 5000), (0.35, 2400), (1, 220)),
    "Heavy Pass": ((0, 90), (0.5, 800), (1, 110)),
    "Blade Cut": ((0, 2500), (0.4, 8500), (1, 3000)),
    "Wind Rush": ((0, 500), (0.3, 1500), (0.7, 900), (1, 1800)),
    "Spin By": ((0, 400), (0.25, 2200), (0.5, 500), (0.75, 2400), (1, 350)),
    "Cloth Flick": ((0, 1200), (0.2, 3200), (1, 700)),
}
WHOOSH_SPEEDS = {"Snap": 0.28, "Quick": 0.5, "Smooth": 0.85, "Slow": 1.4, "Long": 2.2, "Deep Tail": 1.1}


def whoosh(rng, shape, length, tail):
    n = secs(length)
    xs = [p for p, _ in shape]
    ys = [np.log2(v) for _, v in shape]
    scale = 2.0 ** rng.uniform(-0.2, 0.2)
    body = dsp.sweep(dsp.noise(n, rng, "pink"), lambda p: scale * 2.0 ** np.interp(p, xs, ys), 0.75)
    air = dsp.sweep(dsp.noise(n, rng), lambda p: scale * 2.6 * 2.0 ** np.interp(p, xs, ys), 0.5)
    peak = rng.uniform(0.42, 0.68)
    env = dsp.env_points(n, [(0, 0), (peak * 0.5, 0.18), (peak, 1.0), (peak + (1 - peak) * 0.45, 0.3), (1, 0)])
    mono = (body + 0.35 * air) * env
    if tail:
        low = dsp.sine(np.linspace(140, 45, n), n) * env * 0.04
        mono = dsp.reverb(mono + low, rng, 1.2, 0.45)
    direction = rng.choice([-1.0, 1.0])
    pan = direction * np.linspace(-0.85, 0.85, len(mono))
    return dsp.finish(dsp.stereo(mono, pan), fade_out=0.05)


# ── impact ──────────────────────────────────────────────────────────────


def impact(rng, kind, size):
    length = {"Small": 0.45, "Medium": 0.9, "Big": 1.6, "Huge": 2.8, "Tight": 0.3}[size]
    weight = {"Small": 1.5, "Medium": 1.0, "Big": 0.75, "Huge": 0.55, "Tight": 1.25}[size]
    weight *= 2.0 ** rng.uniform(-0.12, 0.12)
    n = secs(length)
    t = np.arange(n) / SR
    click = dsp.noise(n, rng) * dsp.env_perc(n, 0.0005, 0.012)
    if kind == "Boom":
        f = 34 * weight + 120 * weight * np.exp(-t * 18)
        out = dsp.sine(f, n) * dsp.env_perc(n, 0.002, length)
        out += dsp.filt(dsp.noise(n, rng, "brown"), 0, 260 * weight) * dsp.env_perc(n, 0.001, length * 0.6) * 0.8
    elif kind == "Thud":
        f = 55 * weight + 90 * np.exp(-t * 40)
        out = dsp.sine(f, n) * dsp.env_perc(n, 0.002, length * 0.35)
        out += dsp.filt(dsp.noise(n, rng), 0, 500 * weight) * dsp.env_perc(n, 0.001, 0.09) * 1.4
    elif kind == "Punch":
        f = 70 * weight + 260 * np.exp(-t * 55)
        out = dsp.sine(f, n) * dsp.env_perc(n, 0.001, length * 0.22)
        out += dsp.filt(dsp.noise(n, rng), 700 * weight, 3800) * dsp.env_perc(n, 0.001, 0.05) * 1.1
    elif kind == "Slam":
        out = dsp.filt(dsp.noise(n, rng, "pink"), 60, 4200 * weight) * dsp.env_perc(n, 0.001, length * 0.4)
        out += dsp.sine(48 * weight + 60 * np.exp(-t * 25), n) * dsp.env_perc(n, 0.001, length * 0.55)
        for delay in (0.028, 0.061, 0.11):
            place(out, delay, out[: n // 3].copy(), 0.25)
    elif kind == "Metal Hit":
        base = rng.uniform(180, 320) * weight
        out = np.zeros(n)
        for ratio, level in ((1, 1), (1.59, 0.8), (2.14, 0.6), (2.92, 0.55), (4.07, 0.4), (5.43, 0.3), (6.8, 0.2)):
            out += level * dsp.sine(base * ratio * rng.uniform(0.99, 1.01), n) * dsp.env_perc(n, 0.0008, length / ratio**0.4)
        out += dsp.filt(dsp.noise(n, rng), 2000) * dsp.env_perc(n, 0.0005, 0.04)
    elif kind == "Wood Knock":
        base = rng.uniform(150, 260) * weight
        out = np.zeros(n)
        for ratio, level in ((1, 1), (2.45, 0.5), (4.1, 0.25)):
            out += level * dsp.sine(base * ratio, n) * dsp.env_perc(n, 0.0005, 0.12 * length**0.5 / ratio**0.5)
        out += dsp.filt(dsp.noise(n, rng), 500, 2500) * dsp.env_perc(n, 0.0005, 0.02)
    elif kind == "Glass Break":
        out = dsp.filt(dsp.noise(n, rng), 2500) * dsp.env_perc(n, 0.001, length * 0.35) * 0.8
        for _ in range(int(14 + 30 * length)):
            at = rng.exponential(length * 0.12)
            place(out, at, bell(rng.uniform(1800, 7500) * weight, 0.18), rng.uniform(0.1, 0.45))
    elif kind == "Cinematic Braam":
        length = max(length * 1.6, 1.2)
        n = secs(length)
        root = hz(rng.choice([29, 31, 33, 34])) * weight**0.3
        out = sum(dsp.saw(root * r, n) * g for r, g in ((1, 1), (1.005, 0.8), (0.995, 0.8), (2.0, 0.5), (3.0, 0.3)))
        out = dsp.filt(out, 30, 1400) * dsp.env_points(n, [(0, 0), (0.04, 1), (0.5, 0.75), (1, 0)])
        click = np.zeros(n)
    else:  # Sub Drop
        n = secs(length * 1.3)
        t = np.arange(n) / SR
        f = 28 * weight + 190 * np.exp(-t * (4.5 / length))
        out = np.tanh(dsp.sine(f, n) * 1.8) * dsp.env_perc(n, 0.004, length * 1.3)
        click = np.zeros(n)
    out = out / (np.max(np.abs(out)) or 1.0) + 0.3 * click[: len(out)]
    if size in ("Big", "Huge"):
        out = dsp.reverb(out, rng, 1.0 if size == "Big" else 2.0, 0.35, 3000)
    return dsp.finish(dsp.widen(out, 11, 0.2), fade_out=0.08)


IMPACT_KINDS = ["Boom", "Thud", "Punch", "Slam", "Metal Hit", "Wood Knock", "Glass Break", "Cinematic Braam", "Sub Drop"]
IMPACT_SIZES = ["Tight", "Small", "Medium", "Big", "Huge"]


# ── riser ───────────────────────────────────────────────────────────────


def riser(rng, kind, length):
    n = secs(length)
    pos = np.linspace(0, 1, n)
    swell = pos**2.2
    base = hz(rng.integers(45, 58))
    if kind == "Noise Riser":
        out = dsp.sweep(dsp.noise(n, rng), lambda p: 200 * 2 ** (p * 5.5), 0.8) * swell
    elif kind == "Synth Riser":
        f = base * 2 ** (pos * 2)
        out = dsp.filt(dsp.saw(f, n) + dsp.saw(f * 1.007, n), 100, 7000) * swell
    elif kind == "Tension Strings":
        out = np.zeros(n)
        for ratio in (1.0, 1.0595, 1.498, 2.02):
            f = base * ratio * (1 + 0.25 * pos**2) * (1 + 0.006 * np.sin(TAU * 5.5 * pos * length + ratio))
            out += dsp.saw(f, n)
        out = dsp.filt(out, 200, 4500) * swell
    elif kind == "Pulse Build":
        rate = 3 + 17 * pos**2
        gate = 0.5 + 0.5 * np.sign(np.sin(TAU * dsp.phase_of(rate, n)))
        out = dsp.filt(dsp.square(base * 2 ** pos, n) * gate, 80, 5000) * (0.25 + 0.75 * swell)
    elif kind == "Shepard Climb":
        out = np.zeros(n)
        for octave in range(6):
            step = np.mod(octave + pos * 2.0, 6.0)
            out += dsp.sine(55 * 2**step, n) * np.sin(np.pi * step / 6) ** 2
        out *= 0.2 + 0.8 * pos
    elif kind == "Reverse Cymbal":
        hit = dsp.filt(dsp.noise(n, rng), 3000, 14000) * dsp.env_perc(n, 0.001, length)
        out = hit[::-1].copy()
    elif kind == "Downlifter":
        f = base * 4 * 2 ** (-pos * 3.5)
        out = dsp.filt(dsp.saw(f, n), 60, 5000) * 0.5 + dsp.sweep(dsp.noise(n, rng), lambda p: 8000 * 2 ** (-p * 5), 0.8)
        out *= (1 - pos) ** 1.3
    else:  # Power Down
        f = base * 3 * (1 - pos) ** 1.5 + 20
        out = (dsp.square(f, n, 0.3) * 0.4 + dsp.sine(f * 2, n)) * np.clip((1 - pos) * 3, 0, 1)
        out = dsp.filt(out, 30, 4000)
    out = dsp.reverb(out, rng, 0.5, 0.2)
    return dsp.finish(dsp.widen(out, 13, 0.3), fade_out=0.02)


RISER_KINDS = ["Noise Riser", "Synth Riser", "Tension Strings", "Pulse Build", "Shepard Climb", "Reverse Cymbal", "Downlifter", "Power Down"]
RISER_LENGTHS = {"1s": 1.0, "2s": 2.0, "3s": 3.0, "5s": 5.0, "8s": 8.0}


# ── pop ─────────────────────────────────────────────────────────────────


def pop(rng, kind, note):
    f = hz(note) * 2 ** rng.uniform(-0.03, 0.03)
    n = secs(0.16)
    t = np.arange(n) / SR
    if kind == "Bubble":
        out = dsp.sine(f * (1 + 1.4 * np.clip(t / 0.05, 0, 1)), n) * dsp.env_perc(n, 0.004, 0.09)
    elif kind == "Soft Pop":
        out = dsp.sine(f * (0.55 + 0.45 * np.exp(-t * 45)) * 1.8, n) * dsp.env_perc(n, 0.001, 0.07)
    elif kind == "Cork":
        out = dsp.sine(f * (2.2 - 1.3 * np.exp(-t * 80)), n) * dsp.env_perc(n, 0.001, 0.05)
        out += dsp.filt(dsp.noise(n, rng), 600, 3000) * dsp.env_perc(n, 0.0005, 0.018) * 0.7
    elif kind == "Water Drop":
        n = secs(0.3)
        t = np.arange(n) / SR
        out = dsp.sine(f * 1.5 * (1 + 2.5 * t**1.2 * 6), n) * dsp.env_perc(n, 0.006, 0.12)
        out = dsp.reverb(out, rng, 0.4, 0.3)
    elif kind == "Double Pop":
        n = secs(0.3)
        out = np.zeros(n)
        one = dsp.sine(f * (1 + np.clip(np.arange(secs(0.1)) / SR / 0.04, 0, 1)), secs(0.1)) * dsp.env_perc(secs(0.1), 0.002, 0.06)
        place(out, 0, one, 0.8)
        place(out, 0.09, np.interp(np.arange(0, len(one), 1.25), np.arange(len(one)), one))
    elif kind == "Plop":
        out = dsp.sine(f * (0.4 + 1.1 * np.exp(-t * 30)), n) * dsp.env_perc(n, 0.002, 0.12)
    else:  # Mouth Pop
        out = dsp.sweep(dsp.noise(n, rng), lambda p: f * (2.5 - 1.5 * p), 0.3, 512) * dsp.env_perc(n, 0.0008, 0.06)
        out += 0.5 * dsp.sine(f, n) * dsp.env_perc(n, 0.001, 0.035)
    return dsp.finish(out, fade_out=0.008)


POP_KINDS = ["Bubble", "Soft Pop", "Cork", "Water Drop", "Double Pop", "Plop", "Mouth Pop"]
POP_NOTES = {"Low": 55, "Mid": 62, "Bright": 69, "High": 76, "Tiny": 83}


# ── click ───────────────────────────────────────────────────────────────


def click(rng, kind, tone):
    scale = {"Dull": 0.5, "Warm": 0.75, "Crisp": 1.0, "Sharp": 1.45, "Tiny": 2.0}[tone]
    scale *= 2 ** rng.uniform(-0.1, 0.1)
    n = secs(0.09)

    def tick(freq, decay, grit=0.6):
        body = dsp.sine(freq * scale, n) * dsp.env_perc(n, 0.0002, decay)
        hiss = dsp.filt(dsp.noise(n, rng), freq * scale * 0.8, min(freq * scale * 4, 18000))
        return body + grit * hiss * dsp.env_perc(n, 0.0002, decay * 0.5)

    out = np.zeros(secs(0.3))
    if kind == "Mouse":
        place(out, 0, tick(2600, 0.008))
        place(out, 0.075, tick(3100, 0.006), 0.6)
    elif kind == "Switch":
        place(out, 0, tick(1500, 0.015, 1.0))
        place(out, 0.028, tick(850, 0.035), 0.9)
    elif kind == "Keyboard":
        place(out, 0, tick(3400, 0.006, 1.4), 0.7)
        place(out, 0.006, tick(420, 0.045, 0.3))
    elif kind == "Camera Shutter":
        for at, gain in ((0.0, 1.0), (0.085, 0.8)):
            place(out, at, tick(2200, 0.022, 2.2), gain)
            place(out, at + 0.012, tick(900, 0.03, 1.5), gain * 0.6)
    elif kind == "Tick":
        place(out, 0, tick(4200, 0.012, 0.2))
    elif kind == "Tap":
        place(out, 0, tick(700, 0.03, 0.25))
    elif kind == "Latch":
        place(out, 0, tick(1100, 0.025, 1.2), 0.6)
        place(out, 0.06, tick(1900, 0.04, 0.8))
        place(out, 0.066, tick(620, 0.06, 0.5), 0.7)
    else:  # Typewriter
        place(out, 0, tick(2900, 0.012, 2.0))
        place(out, 0.008, tick(1350, 0.05, 0.4), 0.7)
        place(out, 0.02, tick(5200, 0.03, 0.2), 0.25)
    return dsp.finish(out, fade_out=0.004)


CLICK_KINDS = ["Mouse", "Switch", "Keyboard", "Camera Shutter", "Tick", "Tap", "Latch", "Typewriter"]
CLICK_TONES = ["Dull", "Warm", "Crisp", "Sharp", "Tiny"]


# ── interface ───────────────────────────────────────────────────────────

UI_MOTIFS = {
    "Success": ([0, 4, 7, 12], 0.085),
    "Error": ([7, 1], 0.14),
    "Notify": ([12, 7], 0.11),
    "Message In": ([0, 7], 0.07),
    "Message Out": ([7, 14], 0.055),
    "Toggle On": ([0, 12], 0.045),
    "Toggle Off": ([12, 0], 0.045),
    "Level Up": ([0, 2, 4, 7, 9, 12], 0.06),
    "Reminder": ([4, 4, 9], 0.17),
    "Confirm": ([2, 9], 0.09),
    "Cancel": ([9, 2], 0.09),
}
UI_VOICES = ["Glass", "Marimba", "Digital", "Soft"]


def interface(rng, motif, voice, root):
    notes, step = UI_MOTIFS[motif]
    ring = 0.5 if voice == "Glass" else 0.3
    out = np.zeros(secs(step * len(notes) + ring + 0.1))
    for i, semitone in enumerate(notes):
        f = hz(root + semitone)
        n = secs(ring)
        if voice == "Glass":
            tone = bell(f, ring, ((1, 1), (2.01, 0.3), (3.98, 0.15), (6.1, 0.06)))
        elif voice == "Marimba":
            tone = bell(f, ring, ((1, 1), (3.93, 0.35), (9.2, 0.08)))
        elif voice == "Digital":
            tone = dsp.filt(dsp.square(f, n, 0.25), 100, 7000) * dsp.env_perc(n, 0.002, ring * 0.45)
        else:
            tone = (dsp.triangle(f, n) + 0.3 * dsp.sine(f * 2, n)) * dsp.env_perc(n, 0.012, ring * 0.7)
        place(out, i * step, tone, 0.8 if i < len(notes) - 1 else 1.0)
    return dsp.finish(dsp.widen(dsp.reverb(out, rng, 0.5, 0.18), 7, 0.25), fade_out=0.03)


# ── glitch ──────────────────────────────────────────────────────────────


def glitch(rng, kind, length):
    n = secs(length)
    out = np.zeros(n)
    if kind == "Data Burst":
        at = 0
        while at < n:
            size = int(rng.integers(secs(0.008), secs(0.05)))
            f = rng.uniform(150, 6000)
            piece = dsp.square(f, size, rng.uniform(0.1, 0.5)) if rng.random() < 0.6 else dsp.noise(size, rng)
            end = min(at + size, n)
            out[at:end] = piece[: end - at] * rng.choice([0.0, 0.5, 1.0])
            at = end
    elif kind == "Stutter":
        grain_n = secs(rng.uniform(0.025, 0.06))
        grain = dsp.saw(np.linspace(rng.uniform(200, 900), rng.uniform(900, 2000), grain_n), grain_n)
        step = grain_n
        at = 0
        while at < n:
            end = min(at + step, n)
            out[at:end] = np.resize(grain, end - at)
            at = end
            if rng.random() < 0.18:
                step = max(int(step * rng.choice([0.5, 0.75, 1.5])), secs(0.006))
    elif kind == "Bitcrush":
        f = np.interp(np.arange(n), np.linspace(0, n, 9), rng.uniform(100, 2500, 9))
        raw = dsp.sine(f, n) + 0.3 * dsp.noise(n, rng)
        hold = int(rng.integers(6, 24))
        out = np.round(raw[(np.arange(n) // hold) * hold] * 4) / 4
    elif kind == "Tape Stop":
        pos = np.linspace(0, 1, n)
        f = rng.uniform(300, 500) * (1 - pos) ** 1.7 + 4
        out = (dsp.saw(f, n) + dsp.saw(f * 1.5, n) * 0.5) * (1 - pos**4)
        out = dsp.filt(out, 25, 5000)
    elif kind == "Signal Loss":
        out = dsp.noise(n, rng) * 0.4 + dsp.sine(rng.uniform(900, 1100), n) * 0.5
        gate = np.repeat(rng.random(n // 480 + 1) > 0.42, 480)[:n]
        out *= gate
    elif kind == "Zap":
        t = np.arange(n) / SR
        f = 80 + rng.uniform(3000, 6000) * np.exp(-t * 14 / length)
        mod = dsp.sine(rng.uniform(40, 130), n)
        out = dsp.saw(f * (1 + 0.4 * mod), n) * dsp.env_perc(n, 0.001, length)
    else:  # Scramble
        steps = rng.integers(8, 40)
        freqs = rng.choice([200, 300, 450, 600, 900, 1200, 1800, 2400, 3600], steps)
        f = np.repeat(freqs, n // steps + 1)[:n].astype(float)
        out = dsp.square(f, n, 0.5) * 0.6 + dsp.sine(f * 1.01, n)
        out *= np.repeat(rng.random(steps * 2) > 0.2, n // (steps * 2) + 1)[:n]
    pan = np.repeat(rng.uniform(-0.7, 0.7, n // 2400 + 1), 2400)[:n]
    return dsp.finish(dsp.stereo(out, pan), peak=0.65, fade_out=0.005)


GLITCH_KINDS = ["Data Burst", "Stutter", "Bitcrush", "Tape Stop", "Signal Loss", "Zap", "Scramble"]
GLITCH_LENGTHS = {"Blip": 0.18, "Short": 0.4, "Medium": 0.75, "Long": 1.5, "Extended": 2.4}


# ── retro game ──────────────────────────────────────────────────────────


def retro(rng, kind, variant):
    lift = [0, 3, 7, -5, 10][variant]
    if kind == "Coin":
        out = np.zeros(secs(0.45))
        place(out, 0, dsp.square(hz(83 + lift), secs(0.07)))
        n = secs(0.36)
        place(out, 0.07, dsp.square(hz(88 + lift), n) * dsp.env_perc(n, 0.001, 0.36))
    elif kind == "Jump":
        n = secs(0.18 + 0.04 * variant)
        out = dsp.square(np.linspace(hz(55 + lift), hz(76 + lift), n), n, 0.25 if variant % 2 else 0.5) * dsp.env_points(n, [(0, 1), (0.7, 0.8), (1, 0)])
    elif kind == "Laser":
        n = secs(0.2 + 0.05 * variant)
        t = np.arange(n) / SR
        out = dsp.square(120 + hz(92 + lift) * np.exp(-t * (16 - 2 * variant)), n, 0.3) * dsp.env_points(n, [(0, 1), (1, 0)])
    elif kind == "Power Up":
        out = np.zeros(secs(0.8))
        pattern = [[0, 4, 7, 12, 16, 19, 24], [0, 5, 7, 12, 17, 19, 24], [0, 3, 7, 10, 12, 15, 19], [0, 2, 4, 6, 8, 10, 12], [0, 7, 12, 7, 12, 19, 24]][variant]
        for i, semitone in enumerate(pattern):
            n = secs(0.09)
            place(out, i * 0.065, dsp.square(hz(60 + semitone), n, 0.25) * dsp.env_perc(n, 0.001, 0.12))
    elif kind == "Game Over":
        out = np.zeros(secs(1.5))
        pattern = [[12, 7, 3, 0], [12, 11, 10, 9], [7, 5, 2, -5], [12, 8, 5, -1], [15, 10, 3, -2]][variant]
        for i, semitone in enumerate(pattern):
            n = secs(0.22 if i < 3 else 0.7)
            place(out, i * 0.2, dsp.triangle(hz(60 + semitone), n) * dsp.env_points(n, [(0, 1), (0.8, 0.6), (1, 0)]))
    elif kind == "Explosion":
        n = secs(0.4 + 0.22 * variant)
        hold = np.linspace(6, 90 + 20 * variant, n).astype(int)
        raw = rng.choice([-1.0, 1.0], n)
        index = (np.arange(n) // hold) * hold
        out = raw[np.clip(index, 0, n - 1)] * dsp.env_perc(n, 0.001, n / SR)
    elif kind == "Hurt":
        n = secs(0.16 + 0.03 * variant)
        out = dsp.saw(np.linspace(hz(64 + lift), hz(40 + lift), n), n) * 0.6 + 0.5 * dsp.noise(n, rng) * dsp.env_perc(n, 0.001, 0.08)
        out *= dsp.env_points(n, [(0, 1), (1, 0)])
    else:  # Blip
        n = secs(0.07)
        out = dsp.square(hz(72 + lift), n, [0.5, 0.25, 0.125, 0.4, 0.3][variant]) * dsp.env_points(n, [(0, 1), (0.8, 1), (1, 0)])
    return dsp.finish(dsp.filt(out, 30, 11000), peak=0.62, fade_out=0.008)


RETRO_KINDS = ["Coin", "Jump", "Laser", "Power Up", "Game Over", "Explosion", "Hurt", "Blip"]


# ── cartoon ─────────────────────────────────────────────────────────────


def cartoon(rng, kind, variant):
    base = hz([50, 55, 60, 65, 70][variant]) * 2 ** rng.uniform(-0.05, 0.05)
    if kind == "Boing":
        n = secs(0.7)
        t = np.arange(n) / SR
        wobble = 1 + 0.45 * np.sin(TAU * (14 + 2 * variant) * t) * np.exp(-t * 5)
        out = (dsp.sine(base * wobble, n) + 0.4 * dsp.sine(base * 2.02 * wobble, n)) * dsp.env_perc(n, 0.003, 0.65)
    elif kind in ("Slide Whistle Up", "Slide Whistle Down"):
        n = secs(0.45 + 0.12 * variant)
        pos = np.linspace(0, 1, n)
        if kind.endswith("Down"):
            pos = 1 - pos
        f = base * 2 * 2 ** (pos * 1.6) * (1 + 0.012 * np.sin(TAU * 7 * np.arange(n) / SR))
        out = dsp.sine(f, n) + 0.12 * dsp.filt(dsp.noise(n, rng), 2000, 6000)
        out *= dsp.env_adsr(n, 0.04, 0.05, 0.9, 0.09)
    elif kind == "Zip":
        n = secs(0.22 + 0.05 * variant)
        pos = np.linspace(0, 1, n)
        rate = base * 0.3 * 2 ** (pos * 3)
        out = dsp.filt(dsp.saw(rate, n), 300, 7000) * dsp.env_points(n, [(0, 0), (0.1, 1), (0.9, 1), (1, 0)])
    elif kind == "Squeak":
        n = secs(0.16 + 0.03 * variant)
        pos = np.linspace(0, 1, n)
        f = base * 5 * (1 + 0.35 * np.sin(np.pi * pos))
        out = dsp.sine(f + 180 * dsp.sine(f * 0.5, n), n) * dsp.env_adsr(n, 0.015, 0.03, 0.8, 0.04)
    elif kind == "Wobble":
        n = secs(0.9)
        t = np.arange(n) / SR
        f = base * (1 + 0.18 * np.sin(TAU * (5 + variant) * t))
        out = dsp.triangle(f, n) * dsp.env_points(n, [(0, 0), (0.05, 1), (0.6, 0.7), (1, 0)])
    elif kind == "Bonk":
        n = secs(0.35)
        out = bell(base * 2.5, 0.35, ((1, 1), (1.51, 0.7), (2.9, 0.3))) + dsp.sine(base, n) * dsp.env_perc(n, 0.001, 0.12)
    else:  # Pluck Gag
        out = np.zeros(secs(0.7))
        steps = [[0, -5], [0, 1, 2], [7, 0], [0, 6, 0], [12, 11, 10, 9]][variant]
        for i, semitone in enumerate(steps):
            n = secs(0.25)
            f = base * 2 ** (semitone / 12)
            place(out, i * 0.13, (dsp.triangle(f, n) + 0.3 * dsp.sine(f * 3, n)) * dsp.env_perc(n, 0.002, 0.18))
    return dsp.finish(dsp.widen(out, 8, 0.15), peak=0.8, fade_out=0.02)


CARTOON_KINDS = ["Boing", "Slide Whistle Up", "Slide Whistle Down", "Zip", "Squeak", "Wobble", "Bonk", "Pluck Gag"]


# ── magic ───────────────────────────────────────────────────────────────


def magic(rng, kind, variant):
    scale = [[0, 4, 7, 11], [0, 2, 4, 7, 9], [0, 3, 7, 10], [0, 2, 6, 7, 11], [0, 5, 7, 12]][variant]
    root = 76 + [0, 2, -3, 4, -1][variant]
    notes = [root + 12 * o + s for o in range(3) for s in scale]
    length = 1.8
    out = np.zeros(secs(length))
    if kind == "Sparkle":
        for _ in range(26):
            at = rng.uniform(0, 0.9)
            place(out, at, bell(hz(rng.choice(notes)), 0.35), rng.uniform(0.15, 0.6))
    elif kind == "Sweep Up":
        for i, note in enumerate(notes):
            place(out, i * 0.045, bell(hz(note), 0.5), 0.3 + 0.5 * i / len(notes))
    elif kind == "Sweep Down":
        for i, note in enumerate(reversed(notes)):
            place(out, i * 0.045, bell(hz(note), 0.5), 0.8 - 0.4 * i / len(notes))
    elif kind == "Shimmer":
        n = len(out)
        t = np.arange(n) / SR
        for note in notes[4:12]:
            out += dsp.sine(hz(note) * (1 + 0.003 * np.sin(TAU * rng.uniform(3, 8) * t)), n) * (0.5 + 0.5 * np.sin(TAU * rng.uniform(2, 9) * t))
        out *= dsp.env_points(n, [(0, 0), (0.25, 1), (1, 0)]) * 0.2
    else:  # Wand
        n = secs(0.35)
        place(out, 0, dsp.sweep(dsp.noise(n, rng), lambda p: 1500 * 2 ** (p * 2.6), 0.4) * dsp.env_points(n, [(0, 0), (0.8, 1), (1, 0)]))
        for note in notes[5:9]:
            place(out, 0.3, bell(hz(note), 1.2), 0.4)
    wet = dsp.reverb(out, rng, 1.6, 0.45, 10000)
    return dsp.finish(dsp.widen(wet, 17, 0.45), peak=0.75, fade_out=0.2)


MAGIC_KINDS = ["Sparkle", "Sweep Up", "Sweep Down", "Shimmer", "Wand"]


# ── nature and places ───────────────────────────────────────────────────


def loopable(x: np.ndarray, overlap: float = 0.6) -> np.ndarray:
    """Folds the last `overlap` seconds over the first, so the end of the
    file runs into its start."""
    n = secs(overlap)
    fade = np.linspace(0, 1, n)
    out = x[..., : x.shape[-1] - n].copy()
    out[..., :n] = x[..., :n] * np.sqrt(fade) + x[..., -n:] * np.sqrt(1 - fade)
    return out


def ambience(rng, kind, variant):
    seconds = 10.0
    n = secs(seconds + 0.6)
    t = np.arange(n) / SR

    def slow(low, high, rate):
        points = max(int((seconds + 0.6) * rate), 2)
        return np.interp(np.arange(n), np.linspace(0, n, points), rng.uniform(low, high, points))

    def one_side():
        out = np.zeros(n)
        if kind == "Rain":
            density = [60, 180, 420][variant]
            out = dsp.filt(dsp.noise(n, rng, "pink"), 300, [5000, 7000, 9500][variant]) * [0.25, 0.45, 0.8][variant]
            for _ in range(int(density * seconds)):
                place(out, rng.uniform(0, seconds), bell(rng.uniform(1200, 6000), 0.02, ((1, 1),)), rng.uniform(0.03, 0.4))
        elif kind == "Wind":
            centre = slow(*[(200, 600), (300, 1100), (500, 2200)][variant], 0.6)
            out = dsp.sweep(dsp.noise(n, rng, "pink"), lambda p: centre[min(int(p * (n - 1)), n - 1)], 0.6) * slow(0.3, 1.0, 0.8)
        elif kind == "Ocean Waves":
            period = [4.0, 5.3, 7.0][variant]
            swell = 0.08 + np.clip(np.sin(TAU * t / period + rng.uniform(0, 0.3)), 0, 1) ** 2
            out = dsp.filt(dsp.noise(n, rng, "pink"), 60, 3500) * swell
            out += 0.35 * dsp.filt(dsp.noise(n, rng), 2500, 9000) * np.roll(swell, secs(0.7)) ** 2
        elif kind == "Campfire":
            out = dsp.filt(dsp.noise(n, rng, "brown"), 40, 600) * slow(0.4, 0.8, 3)
            for _ in range(int([8, 18, 35][variant] * seconds)):
                size = int(rng.integers(40, 500))
                crack = dsp.filt(dsp.noise(size, rng), 900) * np.exp(-np.linspace(0, 6, size))
                place(out, rng.uniform(0, seconds), crack, rng.pareto(2.5) * 0.35)
        elif kind == "Night Crickets":
            out = dsp.filt(dsp.noise(n, rng, "pink"), 80, 900) * 0.08
            for _ in range([2, 4, 7][variant]):
                f = rng.uniform(3600, 5200)
                rate = rng.uniform(1.4, 2.6)
                gate = (np.mod(t * rate + rng.random(), 1) < 0.35) * (np.mod(t * 32, 1) < 0.55)
                out += dsp.sine(f, n) * dsp.filt(gate.astype(float), 0, 300) * rng.uniform(0.05, 0.2)
        elif kind == "Forest Birds":
            out = dsp.filt(dsp.noise(n, rng, "pink"), 200, 4000) * 0.06 * slow(0.5, 1, 1)
            for _ in range([5, 11, 22][variant]):
                at = rng.uniform(0, seconds - 1)
                f0 = rng.uniform(2000, 5200)
                bend = rng.uniform(-0.4, 0.6)
                reps = int(rng.integers(1, 6))
                length = rng.uniform(0.05, 0.14)
                for r in range(reps):
                    m = secs(length)
                    pos = np.linspace(0, 1, m)
                    chirp = dsp.sine(f0 * (1 + bend * np.sin(np.pi * pos * rng.uniform(0.7, 1.6))), m) * np.sin(np.pi * pos) ** 2
                    place(out, at + r * length * 1.5, chirp, rng.uniform(0.08, 0.3))
        elif kind == "Stream":
            out = dsp.filt(dsp.noise(n, rng, "pink"), 500, 5000) * 0.2
            for _ in range(int([25, 55, 110][variant] * seconds)):
                m = secs(rng.uniform(0.012, 0.05))
                f = rng.uniform(350, 1800)
                drop = dsp.sine(np.linspace(f, f * rng.uniform(1.2, 2.2), m), m) * np.sin(np.pi * np.linspace(0, 1, m))
                place(out, rng.uniform(0, seconds), drop, rng.uniform(0.04, 0.2))
        elif kind == "Thunderstorm":
            out = dsp.filt(dsp.noise(n, rng, "pink"), 300, 6000) * 0.18
            for _ in range([1, 2, 3][variant]):
                at = rng.uniform(0.3, seconds - 3.5)
                m = secs(3.2)
                roll = dsp.filt(dsp.noise(m, rng, "brown"), 30, rng.uniform(180, 500))
                wobble = np.interp(np.arange(m), np.linspace(0, m, 14), rng.uniform(0.2, 1, 14))
                place(out, at, roll * wobble * dsp.env_perc(m, 0.04, 3.2), 1.6)
        elif kind == "Room Tone":
            out = dsp.filt(dsp.noise(n, rng, "brown"), 30, [250, 500, 1100][variant])
            out += 0.05 * dsp.sine([50, 60, 100][variant], n)
        elif kind == "City Street":
            out = dsp.filt(dsp.noise(n, rng, "brown"), 40, 900) * slow(0.5, 1.0, 0.7)
            for _ in range([2, 4, 6][variant]):
                m = secs(rng.uniform(1.8, 3.2))
                pos = np.linspace(0, 1, m)
                car = dsp.filt(dsp.noise(m, rng, "pink"), 100, rng.uniform(900, 2200)) * np.sin(np.pi * pos) ** 3
                place(out, rng.uniform(0, seconds - 3), car, rng.uniform(0.4, 0.9))
            if variant:
                m = secs(0.25)
                horn = (dsp.square(392, m) + dsp.square(494, m)) * dsp.env_adsr(m, 0.02, 0.02, 0.9, 0.04)
                place(out, rng.uniform(2, 8), dsp.filt(horn, 200, 2500), 0.08)
        elif kind == "Heartbeat":
            bpm = [58, 76, 118][variant]
            beat = 0
            while beat * 60 / bpm < seconds:
                for offset, gain, f in ((0.0, 1.0, 55), (0.26 * 70 / bpm, 0.65, 68)):
                    m = secs(0.18)
                    thump = dsp.sine(f * (1 + 0.6 * np.exp(-np.arange(m) / SR * 30)), m) * dsp.env_perc(m, 0.008, 0.16)
                    place(out, beat * 60 / bpm + offset, thump, gain)
                beat += 1
        else:  # Clock Ticking
            step = [1.0, 0.5, 0.25][variant]
            count = 0
            while count * step < seconds:
                f = 2400 if count % 2 == 0 else 1900
                m = secs(0.06)
                place(out, count * step, dsp.filt(dsp.noise(m, rng), f, f * 2.5) * dsp.env_perc(m, 0.0005, 0.02) + bell(f, 0.06, ((1, 0.6), (1.7, 0.3)))[:m], 1.0)
                count += 1
        return out / (np.max(np.abs(out)) or 1.0)

    if kind in ("Heartbeat", "Clock Ticking"):
        mono = one_side()
        both = np.stack((mono, mono))[:, : secs(seconds)]
    else:
        left = one_side()
        right = one_side()
        both = loopable(np.stack((left * 0.85 + right * 0.15, right * 0.85 + left * 0.15)))
    quiet = {"Room Tone": 0.35, "Night Crickets": 0.6, "Forest Birds": 0.6}.get(kind, 0.8)
    return dsp.finish(both, peak=quiet, trim=False)


AMBIENCE_KINDS = [
    "Rain", "Wind", "Ocean Waves", "Campfire", "Night Crickets", "Forest Birds", "Stream",
    "Thunderstorm", "Room Tone", "City Street", "Heartbeat", "Clock Ticking",
]
AMBIENCE_VARIANTS = {
    "Rain": ["Drizzle", "Shower", "Downpour"],
    "Wind": ["Breeze", "Gusts", "Gale"],
    "Ocean Waves": ["Choppy", "Rolling", "Slow Swell"],
    "Campfire": ["Embers", "Crackling", "Roaring"],
    "Night Crickets": ["Sparse", "Chorus", "Dense"],
    "Forest Birds": ["Dawn", "Morning", "Busy"],
    "Stream": ["Trickle", "Brook", "Rapids"],
    "Thunderstorm": ["Distant", "Passing", "Heavy"],
    "Room Tone": ["Quiet", "Office", "Open Window"],
    "City Street": ["Calm", "Traffic", "Rush"],
    "Heartbeat": ["Resting", "Alert", "Racing"],
    "Clock Ticking": ["Seconds", "Half Time", "Urgent"],
}


def specs() -> list[dict]:
    """Every effect the pack makes: id, name, category, and how to draw it."""
    out: list[dict] = []

    def add(category, name, fn, *args):
        ident = f"{slug(category)}-{slug(name)}"
        out.append({"id": ident, "name": name, "category": category, "fn": fn, "args": args})

    for shape, curve in WHOOSH_SHAPES.items():
        for speed, length in WHOOSH_SPEEDS.items():
            add("Whoosh", f"{shape} {speed}", whoosh, curve, length, speed == "Deep Tail")
    for kind in IMPACT_KINDS:
        for size in IMPACT_SIZES:
            add("Impact", f"{kind} {size}", impact, kind, size)
    for kind in RISER_KINDS:
        for label, length in RISER_LENGTHS.items():
            add("Riser", f"{kind} {label}", riser, kind, length)
    for kind in POP_KINDS:
        for label, note in POP_NOTES.items():
            add("Pop", f"{kind} {label}", pop, kind, note)
    for kind in CLICK_KINDS:
        for tone in CLICK_TONES:
            add("Click", f"{kind} {tone}", click, kind, tone)
    for row, motif in enumerate(UI_MOTIFS):
        for column, voice in enumerate(UI_VOICES):
            add("UI", f"{motif} {voice}", interface, motif, voice, 72 + (row * 2 + column * 3) % 7 - 3)
    for kind in GLITCH_KINDS:
        for label, length in GLITCH_LENGTHS.items():
            add("Glitch", f"{kind} {label}", glitch, kind, length)
    for kind in RETRO_KINDS:
        for variant in range(5):
            add("Retro", f"{kind} {'ABCDE'[variant]}", retro, kind, variant)
    for kind in CARTOON_KINDS:
        for variant in range(5):
            add("Cartoon", f"{kind} {'ABCDE'[variant]}", cartoon, kind, variant)
    for kind in MAGIC_KINDS:
        for variant in range(5):
            add("Magic", f"{kind} {'ABCDE'[variant]}", magic, kind, variant)
    for kind in AMBIENCE_KINDS:
        for variant in range(3):
            add("Ambience", f"{kind} {AMBIENCE_VARIANTS[kind][variant]}", ambience, kind, variant)
    return out


def render(spec: dict) -> np.ndarray:
    return spec["fn"](seeded("sfx", spec["id"]), *spec["args"])
