#!/usr/bin/env python3
"""Takes for the on-device Burmese voice gate (docs/perf/nara-mini.md): every Nara Mini v1 voice in <model> speaks the
Voice Bench sentences (docs/perf/voice-bench/sentences.my.txt, lines 1-5) and the gate's extra lines
(docs/perf/voice-bench/tts-lines.my.txt, lines 6-25) through the model's own published frontend and ONNX graphs, as
its synthesize.py does but with the two sessions loaded once per voice. Writes <out>/takes/<voice>-<n>.wav (24 kHz
16-bit mono) and <out>/nara-mini.json: per voice the load time, the seconds of sound and the seconds it took (real-time
factor), any failed line; and, right after the first voice's lines, a 10-minute script through its sessions with the
peak memory (one voice loaded).
Threads: the app's rule, two cores left, 2 ... 4.
Fix round (host side, no retraining), off unless set: NARA_LEAD_FRAMES caps the frames the encoder gives the start pad
(its silence before the first sound; 8 frames = 0.2 s), NARA_SPEED is a JSON map voice -> speed (durations / speed,
through their running total: a phoneme lasts 1-4 frames, so rounding each one alone would leave most as they were).
Usage: nara-mini-takes.py <model folder (synthesize.py, frontend/, onnx/<voice>/)> <out>"""
import json, os, resource, sys, time, wave

model, out = sys.argv[1], sys.argv[2]
sys.path.insert(0, model)
import numpy as np  # noqa: E402
import onnxruntime as ort  # noqa: E402
from synthesize import split_speech  # noqa: E402
from frontend.english import to_tokens  # noqa: E402
from frontend.my_numbers import verbalize  # noqa: E402
from frontend.nara_frontend import phonemize, prepare_names  # noqa: E402

VOICES = ["thazin", "shoon", "ko-banyar", "htet-myat"]
STABILITY_SEC = 600


def lines(path):
    return [l.strip() for l in open(path, encoding="utf-8") if l.strip() and not l.startswith("#")]


texts = lines("docs/perf/voice-bench/sentences.my.txt") + lines("docs/perf/voice-bench/tts-lines.my.txt")
threads = max(2, min(4, (os.cpu_count() or 2) - 2))
LEAD_FRAMES = int(os.environ.get("NARA_LEAD_FRAMES") or 0)
SPEED = json.loads(os.environ.get("NARA_SPEED") or "{}")


class Voice:
    def __init__(self, folder, speed=1.0):
        self.speed = speed
        self.meta = json.load(open(os.path.join(folder, "voice.json"), encoding="utf-8"))
        o = ort.SessionOptions()
        o.intra_op_num_threads = threads
        o.inter_op_num_threads = 1
        p = ["CPUExecutionProvider"]
        self.encoder = ort.InferenceSession(os.path.join(folder, "encoder.onnx"), o, providers=p)
        self.decoder = ort.InferenceSession(os.path.join(folder, "decoder.onnx"), o, providers=p)

    def speak(self, text):
        m, audio = self.meta, []
        for piece in split_speech(verbalize(text)):
            chars = phonemize(to_tokens(prepare_names(piece)))
            tokens = [m["vocab"][c] for c in chars if c in m["vocab"]]
            if not tokens or len(tokens) > 508:
                raise ValueError(f"{len(tokens)} phonemes")
            i = int(np.argmin(np.abs(np.asarray(m["centers"]) - len(tokens))))
            style = np.asarray([m["styles"][i]], dtype=np.float32)
            d, prosody, enc = self.encoder.run(["durations", "prosody", "text"],
                                               {"tokens": np.asarray([[0, *tokens, 0]], dtype=np.int64), "style": style})
            if d.min() < 1 or not 1 <= d.sum() <= 20000:
                raise ValueError("invalid durations")
            if self.speed != 1.0:
                total, done, scaled = 0, 0, []
                for f in d[0].tolist():
                    total += f
                    end = max(done + 1, round(total / self.speed))
                    scaled.append(end - done)
                    done = end
                d = np.asarray([scaled], dtype=np.int64)
            if LEAD_FRAMES:
                d[0][0] = min(d[0][0], LEAD_FRAMES)
            s = self.decoder.run(None, {"prosody": np.repeat(prosody, d[0], axis=2), "text": np.repeat(enc, d[0], axis=2),
                                        "style": style})[0].reshape(-1)
            if s.size < 2400 or not np.isfinite(s).all():
                raise ValueError("invalid audio")
            if audio:
                audio.append(np.zeros(4800, dtype=np.float32))
            audio.append(s)
        return np.clip(np.concatenate(audio), -1, 1)


def save(path, samples):
    with wave.open(path, "wb") as w:
        w.setparams((1, 2, 24000, 0, "NONE", "not compressed"))
        w.writeframes((samples * 32767).astype("<i2").tobytes())


def stability(name, voice, spoken):
    """The lines that spoke ([spoken]) again and again through one voice's sessions until STABILITY_SEC of sound,
    before a second voice is loaded, so the peak memory is one voice's."""
    made, t0, ok, error = 0.0, time.time(), True, None
    try:
        while made < STABILITY_SEC:
            for text in spoken:
                made += voice.speak(text).size / 24000
                if made >= STABILITY_SEC:
                    break
    except Exception as e:
        ok, error = False, str(e)
    return {"voice": name, "audioSec": round(made, 1), "wallSec": round(time.time() - t0, 1), "ok": ok, "error": error,
            "peakRssMb": round(resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024)}


os.makedirs(os.path.join(out, "takes"), exist_ok=True)
report = {"threads": threads, "cores": os.cpu_count(), "onnxruntime": ort.__version__, "lines": len(texts), "voices": {},
          "leadFrames": LEAD_FRAMES, "speed": SPEED}
for v in VOICES:
    folder = os.path.join(model, "onnx", v)
    if not os.path.isdir(folder):
        report["voices"][v] = {"error": "not downloaded"}
        continue
    t0 = time.time()
    voice = Voice(folder, float(SPEED.get(v, 1.0)))
    r = {"loadSec": round(time.time() - t0, 2), "audioSec": 0.0, "synthSec": 0.0, "failed": []}
    spoken = []
    for n, text in enumerate(texts, 1):
        t1 = time.time()
        try:
            s = voice.speak(text)
        except Exception as e:  # a failed line is reported, the others still speak
            r["failed"].append(f"{n}: {e}")
            continue
        r["synthSec"] += time.time() - t1
        r["audioSec"] += s.size / 24000
        spoken.append(text)
        save(os.path.join(out, "takes", f"{v}-{n}.wav"), s)
    r["rtf"] = round(r["synthSec"] / r["audioSec"], 3) if r["audioSec"] else None
    r["audioSec"], r["synthSec"] = round(r["audioSec"], 1), round(r["synthSec"], 1)
    report["voices"][v] = r
    print(v, r, flush=True)
    if "stability" not in report and spoken:
        report["stability"] = stability(v, voice, spoken)
        print("stability", report["stability"], flush=True)
    del voice
json.dump(report, open(os.path.join(out, "nara-mini.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)
