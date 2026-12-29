#!/usr/bin/env python3
"""Generates the coin-drop sound Dosh plays when a payment completes.

The sound is synthesised from scratch (no recorded samples), so it is covered by the
project licence. Run from anywhere: python3 tools/coin_drop.py
"""
import math
import random
import struct
import wave
from pathlib import Path

RATE = 44_100
LENGTH_S = 1.0
FADE_S = 0.15
OUTPUT = Path(__file__).resolve().parent.parent / "app/src/main/res/raw/coin_drop.wav"

# Inharmonic modes of a thin metal disc: (frequency ratio, level, decay time in seconds).
BASE_HZ = 2_200
MODES = [
    (1.00, 1.00, 0.28),
    (1.73, 0.65, 0.20),
    (2.33, 0.50, 0.14),
    (3.91, 0.25, 0.07),
    (4.11, 0.20, 0.06),
]


def strikes():
    """Yields (time, level): bounces whose gaps shrink as the coin settles, then a short rattle."""
    t, gap, level = 0.0, 0.15, 1.0
    while gap > 0.025:
        yield t, level
        t += gap
        gap *= 0.7
        level *= 0.72
    gap = 0.018
    for _ in range(10):
        yield t, level
        t += gap
        gap *= 0.9
        level *= 0.85


def render():
    rng = random.Random(2_100)
    n = int(RATE * LENGTH_S)
    out = [0.0] * n
    for start, level in strikes():
        first = int(start * RATE)
        # Vary each strike slightly so the bounces don't sound mechanical.
        modes = [
            (
                2 * math.pi * BASE_HZ * ratio * rng.uniform(0.997, 1.003) / RATE,
                amp * level * rng.uniform(0.6, 1.0),
                1 / (decay * (0.4 + 0.6 * level) * RATE),
            )
            for ratio, amp, decay in MODES
        ]
        for i in range(first, n):
            k = i - first
            s = sum(a * math.exp(-k * damp) * math.sin(w * k) for w, a, damp in modes)
            if k < 200:  # impact click, ~1 ms time constant
                s += level * 0.5 * rng.uniform(-1, 1) * math.exp(-k / 40)
            out[i] += s

    fade = int(FADE_S * RATE)
    for j in range(fade):
        out[n - fade + j] *= 0.5 * (1 + math.cos(math.pi * j / fade))
    peak = max(abs(x) for x in out)
    return [x * 0.89 / peak for x in out]


def main():
    samples = render()
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    with wave.open(str(OUTPUT), "wb") as f:
        f.setnchannels(1)
        f.setsampwidth(2)
        f.setframerate(RATE)
        f.writeframes(b"".join(struct.pack("<h", round(x * 32767)) for x in samples))
    print(f"Wrote {OUTPUT} ({len(samples) / RATE:.2f} s)")


if __name__ == "__main__":
    main()
