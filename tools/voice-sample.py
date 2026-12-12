#!/usr/bin/env python3
"""A voice's sample for the voice picker (played before its download): Voice Bench lines 1 and 5 of <voice> from a gate
run's takes (<takes>/<voice>-1.wav and -5.wav, 24 kHz 16-bit mono, as tools/nara-mini-takes.py and
tools/voice-clone-takes.py wrote them), 0.4 s of silence between, written as one WAV with a plain header so the same
takes give the same bytes. With <peak dBFS> both lines get one gain that puts the louder peak there (the clone's raw takes
peak near 0 dBFS; the app levels a clone take before use).
Usage: voice-sample.py <takes folder> <voice> <out.wav> [peak dBFS]"""
import array, sys, wave

takes, voice, out = sys.argv[1:4]
peak_db = float(sys.argv[4]) if len(sys.argv) > 4 else None
GAP_SEC = 0.4
parts, params = [], None
for n in (1, 5):
    with wave.open(f"{takes}/{voice}-{n}.wav", "rb") as w:
        p = (w.getnchannels(), w.getsampwidth(), w.getframerate())
        if p != (1, 2, 24000):
            sys.exit(f"{voice}-{n}.wav: {p}, not 24 kHz 16-bit mono")
        params = p
        parts.append(w.readframes(w.getnframes()))
if peak_db is not None:
    samples = [array.array("h", part) for part in parts]
    if sys.byteorder == "big":
        for s in samples: s.byteswap()
    top = max(max(abs(x) for x in s) for s in samples)
    gain = 32767 * 10 ** (peak_db / 20) / top if top else 1.0
    for s in samples:
        for i, x in enumerate(s):
            s[i] = max(-32768, min(32767, round(x * gain)))
        if sys.byteorder == "big": s.byteswap()
    parts = [s.tobytes() for s in samples]
gap = b"\0\0" * int(GAP_SEC * params[2])
with wave.open(out, "wb") as w:
    w.setnchannels(1)
    w.setsampwidth(2)
    w.setframerate(params[2])
    w.writeframes(parts[0] + gap + parts[1])
