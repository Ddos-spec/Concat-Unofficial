# SPDX-License-Identifier: AGPL-3.0-or-later
# SPDX-FileCopyrightText: 2026 CipCit contributors
"""The few synthesis tools the sound and music generators share. numpy only;
ffmpeg for the Vorbis encode."""

from __future__ import annotations

import subprocess
from pathlib import Path

import numpy as np

SR = 48_000
TAU = 2.0 * np.pi


def times(seconds: float) -> np.ndarray:
    return np.arange(int(seconds * SR)) / SR


def phase_of(freq: np.ndarray | float, n: int) -> np.ndarray:
    """The running phase, in cycles, of an oscillator at `freq` Hz."""
    freq = np.broadcast_to(np.asarray(freq, dtype=float), (n,))
    return np.concatenate(([0.0], np.cumsum(freq[:-1]))) / SR


def sine(freq, n: int) -> np.ndarray:
    return np.sin(TAU * phase_of(freq, n))


def _blep(t: np.ndarray, dt: np.ndarray) -> np.ndarray:
    out = np.zeros_like(t)
    low = t < dt
    high = t > 1.0 - dt
    x = t[low] / dt[low]
    out[low] = x + x - x * x - 1.0
    x = (t[high] - 1.0) / dt[high]
    out[high] = x * x + x + x + 1.0
    return out


def saw(freq, n: int) -> np.ndarray:
    freq = np.broadcast_to(np.asarray(freq, dtype=float), (n,))
    t = np.mod(phase_of(freq, n), 1.0)
    dt = np.clip(np.abs(freq) / SR, 1e-9, 0.5)
    return 2.0 * t - 1.0 - _blep(t, dt)


def square(freq, n: int, duty: float = 0.5) -> np.ndarray:
    freq = np.broadcast_to(np.asarray(freq, dtype=float), (n,))
    t = np.mod(phase_of(freq, n), 1.0)
    dt = np.clip(np.abs(freq) / SR, 1e-9, 0.5)
    out = np.where(t < duty, 1.0, -1.0)
    return out + _blep(t, dt) - _blep(np.mod(t - duty, 1.0), dt)


def triangle(freq, n: int) -> np.ndarray:
    t = np.mod(phase_of(freq, n), 1.0)
    return 4.0 * np.abs(t - 0.5) - 1.0


def env_perc(n: int, attack: float, decay: float) -> np.ndarray:
    """A linear attack of `attack` seconds, then an exponential fall that is
    60 dB down `decay` seconds later."""
    t = np.arange(n) / SR
    up = np.clip(t / max(attack, 1e-4), 0.0, 1.0)
    down = np.exp(-6.9 * np.clip(t - attack, 0.0, None) / max(decay, 1e-4))
    return up * down


def env_adsr(n: int, a: float, d: float, s: float, r: float) -> np.ndarray:
    t = np.arange(n) / SR
    length = n / SR
    points_t = [0.0, a, a + d, max(a + d, length - r), length]
    points_v = [0.0, 1.0, s, s, 0.0]
    return np.interp(t, points_t, points_v)


def env_points(n: int, points: list[tuple[float, float]]) -> np.ndarray:
    """A line through (position 0..1, level) points."""
    x = np.linspace(0.0, 1.0, n)
    return np.interp(x, [p for p, _ in points], [v for _, v in points])


def noise(n: int, rng: np.random.Generator, colour: str = "white") -> np.ndarray:
    white = rng.standard_normal(n)
    if colour == "white":
        out = white
    else:
        spectrum = np.fft.rfft(white)
        f = np.fft.rfftfreq(n, 1.0 / SR)
        f[0] = f[1] if n > 1 else 1.0
        power = {"pink": 0.5, "brown": 1.0}[colour]
        spectrum *= (np.maximum(f, 20.0) / 1000.0) ** -power
        out = np.fft.irfft(spectrum, n)
    peak = np.max(np.abs(out)) or 1.0
    return out / peak


def filt(x: np.ndarray, low: float = 0.0, high: float = 0.0, order: int = 4) -> np.ndarray:
    """A zero-phase filter over the whole signal: keeps what is above `low`
    Hz (when given) and below `high` Hz (when given). Circular, so a loop
    stays a loop."""
    n = len(x)
    spectrum = np.fft.rfft(x)
    f = np.fft.rfftfreq(n, 1.0 / SR)
    gain = np.ones_like(f)
    if low > 0:
        ratio = (f / low) ** order
        gain *= ratio / np.sqrt(1.0 + ratio**2)
    if high > 0:
        gain *= 1.0 / np.sqrt(1.0 + (f / high) ** (2 * order))
    return np.fft.irfft(spectrum * gain, n)


def sweep(x: np.ndarray, centre, width: float = 0.6, size: int = 1024) -> np.ndarray:
    """A band-pass whose centre moves: `centre(position)` gives Hz for
    positions 0..1 through the signal, `width` is in octaves."""
    hop = size // 4
    n = len(x)
    padded = np.concatenate((np.zeros(size), x, np.zeros(size)))
    count = (len(padded) - size) // hop + 1
    window = np.hanning(size + 1)[:-1]
    index = np.arange(size)[None, :] + hop * np.arange(count)[:, None]
    frames = padded[index] * window
    spectra = np.fft.rfft(frames, axis=1)
    f = np.fft.rfftfreq(size, 1.0 / SR)
    f[0] = 1.0
    pos = np.clip((hop * np.arange(count) - size / 2) / max(n, 1), 0.0, 1.0)
    fc = np.maximum(np.asarray([centre(p) for p in pos], dtype=float), 20.0)
    octaves = np.log2(f[None, :] / fc[:, None])
    spectra *= np.exp(-0.5 * (octaves / width) ** 2)
    frames = np.fft.irfft(spectra, size, axis=1) * window
    out = np.zeros(len(padded))
    np.add.at(out, index.ravel(), frames.ravel())
    return out[size : size + n] / 1.5


def reverb(
    x: np.ndarray,
    rng: np.random.Generator,
    seconds: float = 1.0,
    mix: float = 0.25,
    tone: float = 6000.0,
    circular: bool = False,
) -> np.ndarray:
    """`x` in a synthetic room. With `circular` the tail wraps to the start,
    which is what keeps a music loop seamless; otherwise the result is longer
    than `x` by the tail."""
    length = int(seconds * SR)
    t = np.arange(length) / SR
    ir = rng.standard_normal(length) * np.exp(-6.9 * t / seconds)
    ir = filt(ir, 120.0, tone)
    ir[: int(0.008 * SR)] = 0.0
    ir /= np.sqrt(np.sum(ir**2)) or 1.0
    total = len(x) if circular else len(x) + length
    size = len(x) if circular else int(2 ** np.ceil(np.log2(total)))
    if circular and length > size:
        ir = ir[:size]
    wet = np.fft.irfft(np.fft.rfft(x, size) * np.fft.rfft(ir, size), size)[:total]
    dry = x if circular else np.concatenate((x, np.zeros(length)))
    return dry * (1.0 - mix * 0.5) + wet * mix


def stereo(x: np.ndarray, pan: np.ndarray | float = 0.0) -> np.ndarray:
    """Mono to stereo at `pan` (-1 left, 1 right), equal power."""
    angle = (np.clip(pan, -1.0, 1.0) + 1.0) * np.pi / 4.0
    return np.stack((x * np.cos(angle), x * np.sin(angle))) * np.sqrt(2.0)


def widen(x: np.ndarray, ms: float = 9.0, amount: float = 0.35) -> np.ndarray:
    delay = int(ms * SR / 1000.0)
    late = np.roll(x, delay)
    late[:delay] = 0.0
    return np.stack((x + amount * late, x - amount * late))


def finish(x: np.ndarray, peak: float = 0.82, fade_out: float = 0.01, trim: bool = True) -> np.ndarray:
    """Stereo, peaking below -1.5 dBFS (room for the Vorbis overshoot on sharp edges), with no silence at the head, a tail
    cut where it is inaudible and ends that do not click."""
    if x.ndim == 1:
        x = np.stack((x, x))
    x = x - x.mean(axis=1, keepdims=True)
    top = np.max(np.abs(x)) or 1.0
    x = x * (peak / top)
    if trim:
        loud = np.flatnonzero(np.max(np.abs(x), axis=0) > 0.0015)
        if len(loud):
            x = x[:, max(loud[0] - 8, 0) : min(loud[-1] + int(0.02 * SR), x.shape[1])]
        head = min(48, x.shape[1])
        x[:, :head] *= np.linspace(0.0, 1.0, head)
        tail = min(int(fade_out * SR), x.shape[1])
        if tail:
            x[:, -tail:] *= np.linspace(1.0, 0.0, tail)
    return x


def encode(x: np.ndarray, path: Path, quality: float = 4.0) -> None:
    """Writes stereo floats as Ogg Vorbis. Bit-exact flags and no metadata,
    so the same samples give the same file from the same ffmpeg."""
    pcm = (np.clip(x.T, -1.0, 1.0) * 32767.0).round().astype("<i2").tobytes()
    path.parent.mkdir(parents=True, exist_ok=True)
    subprocess.run(
        ["ffmpeg", "-hide_banner", "-loglevel", "error", "-y",
         "-f", "s16le", "-ar", str(SR), "-ac", "2", "-i", "pipe:0",
         "-map_metadata", "-1", "-fflags", "+bitexact", "-flags:a", "+bitexact",
         "-c:a", "libvorbis", "-q:a", str(quality), str(path)],
        input=pcm,
        check=True,
    )
