#!/usr/bin/env python3
"""A Nara Mini voice's sample for the voice picker (played before its download): Voice Bench lines 1 and 5 of <voice>
from a gate run's takes (<takes>/<voice>-1.wav and -5.wav, 24 kHz 16-bit mono, as tools/nara-mini-takes.py wrote
them), 0.4 s of silence between, written as one WAV with a plain header so the same takes give the same bytes.
Usage: voice-sample.py <takes folder> <voice> <out.wav>"""
import sys, wave

takes, voice, out = sys.argv[1:4]
GAP_SEC = 0.4
parts, params = [], None
for n in (1, 5):
    with wave.open(f"{takes}/{voice}-{n}.wav", "rb") as w:
        p = (w.getnchannels(), w.getsampwidth(), w.getframerate())
        if p != (1, 2, 24000):
            sys.exit(f"{voice}-{n}.wav: {p}, not 24 kHz 16-bit mono")
        params = p
        parts.append(w.readframes(w.getnframes()))
gap = b"\0\0" * int(GAP_SEC * params[2])
with wave.open(out, "wb") as w:
    w.setnchannels(1)
    w.setsampwidth(2)
    w.setframerate(params[2])
    w.writeframes(parts[0] + gap + parts[1])
