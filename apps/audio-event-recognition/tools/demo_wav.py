#!/usr/bin/env python3
"""Generate a deterministic 48 kHz, stereo fixture with sweep, impulsive noise, and silence."""
import argparse
import math
import random
import struct
import wave


def demo(path):
    rng = random.Random(625)
    rate = 48000
    phase = 0.0
    with wave.open(path, "wb") as out:
        out.setparams((2, 2, rate, 0, "NONE", "not compressed"))
        for part in range(8):
            chunk = bytearray()
            for i in range(rate):
                t = part + i / rate
                phase += 2 * math.pi * (700 + 300 * math.sin(2 * math.pi * 0.7 * t)) / rate
                sweep = math.sin(phase) + 0.21 * math.sin(phase * 3)
                noise = rng.uniform(-1, 1)
                value = 0.33 * sweep if 1 <= t < 3.8 or 5.4 <= t < 7.5 else 0.0
                if 4.3 <= t < 4.55:
                    value += 0.7 * noise * math.exp(-18 * (t - 4.3))
                chunk.extend(struct.pack("<hh", int(value * 30000), int(value * 23000)))
            out.writeframes(chunk)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("output")
    demo(parser.parse_args().output)
