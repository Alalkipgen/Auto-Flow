#!/usr/bin/env python3
"""Reference clips for the on-device transcription gate (docs/perf/on-device-asr.md): the first N distinct sentences of a FLEURS split
(google/fleurs, CC BY 4.0) for en / zh / ja / ko / my / th / hi / yue, streamed from the Hugging Face tarballs (only the first members
are read) and written as 16-bit mono 16 kHz WAV under <dir>/<lang>/, with <dir>/refs.json:
[{"lang", "id", "file", "text", "onsetMs"}] — text = FLEURS's raw transcription; onsetMs = where the speech starts:
for `test` (the gate) the checked value from tools/asr-bench-onsets.json where there is one, else the loudness onset
(onset_ms). Burmese `test` adds N clips of OpenSLR 80 (Google's crowd-sourced Burmese, CC BY-SA 4.0), one speaker after
another, read out of the remote zip by range requests and resampled by ffmpeg.
Usage: asr-bench-clips.py <dir> [N=25] [split=test] [langs=en,zh,ja,ko] — the gate reads `test`; tuning reads `dev`."""
import array, csv, io, json, math, os, subprocess, sys, tarfile, urllib.request, wave, zipfile

LANGS = {"en": "en_us", "zh": "cmn_hans_cn", "ja": "ja_jp", "ko": "ko_kr", "my": "my_mm", "th": "th_th", "hi": "hi_in",
         "yue": "yue_hant_hk"}
BASE = "https://huggingface.co/datasets/google/fleurs/resolve/main/data/"
SLR80 = "https://openslr.elda.org/resources/80/my_mm_female.zip"
out, n = sys.argv[1], int(sys.argv[2]) if len(sys.argv) > 2 else 25
split = sys.argv[3] if len(sys.argv) > 3 else "test"
langs = (sys.argv[4] if len(sys.argv) > 4 else "en,zh,ja,ko").split(",")


def _biquad(x, kind, f, fs=16000, q=0.7071):
    w = 2 * math.pi * f / fs; al = math.sin(w) / (2 * q); c = math.cos(w); a0 = 1 + al
    b = [(1 + c) / 2, -(1 + c), (1 + c) / 2] if kind == "hp" else [(1 - c) / 2, 1 - c, (1 - c) / 2]
    b0, b1, b2, a1, a2 = b[0] / a0, b[1] / a0, b[2] / a0, -2 * c / a0, (1 - al) / a0
    y = [0.0] * len(x); x1 = x2 = y1 = y2 = 0.0
    for i, v in enumerate(x):
        o = b0 * v + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2; x2, x1, y2, y1 = x1, v, y1, o; y[i] = o
    return y


def onset_ms(s):
    """Where the speech starts by loudness alone (independent of Silero and of both engines): the sound band-passed
    to 250 Hz – 4 kHz, 10 ms frames' level; floor = the 10th percentile, peak = the 99th; the start of the first
    100 ms whose frames all reach max(floor + 10 dB, floor + a quarter of the floor-to-peak range, peak - 30 dB) — the
    last term keeps near-silent lead-ins (FLEURS my_mm floors near -110 dB) from counting as speech."""
    x = _biquad(_biquad([v / 32768 for v in s], "hp", 250), "lp", 4000)
    db = [10 * math.log10(max(1e-12, sum(v * v for v in x[i:i + 160]) / 160)) for i in range(0, len(x) - 159, 160)]
    if len(db) < 10: return None  # under 100 ms: no onset to find
    o = sorted(db); floor = o[len(o) // 10]; peak = o[int(len(o) * 0.99)]
    bar = max(floor + 10, floor + (peak - floor) / 4, peak - 30)
    return next((i * 10 for i in range(len(db) - 9) if all(d >= bar for d in db[i:i + 10])), None)


checked = {}
if split == "test":
    with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "asr-bench-onsets.json"), encoding="utf-8") as f:
        checked = {k: v["ms"] for k, v in json.load(f)["onsets"].items()}

class Remote(io.RawIOBase):
    """A remote file read by HTTP range requests, so zipfile reads only the members it needs."""
    def __init__(self, url):
        self.url, self.pos = url, 0
        self.size = int(urllib.request.urlopen(urllib.request.Request(url, method="HEAD"), timeout=60).headers["Content-Length"])
    def readable(self): return True
    def seekable(self): return True
    def tell(self): return self.pos
    def seek(self, off, whence=0):
        self.pos = off if whence == 0 else self.pos + off if whence == 1 else self.size + off
        return self.pos
    def readinto(self, b):
        if self.pos >= self.size or len(b) == 0: return 0
        end = min(self.size, self.pos + len(b)) - 1
        req = urllib.request.Request(self.url, headers={"Range": f"bytes={self.pos}-{end}"})
        data = urllib.request.urlopen(req, timeout=120).read()
        b[:len(data)] = data; self.pos += len(data)
        return len(data)


def slr80(count):
    """[(id, text, 16 kHz samples)] for count OpenSLR 80 clips: each speaker's first clip by name, then each one's second, …"""
    z = zipfile.ZipFile(io.BufferedReader(Remote(SLR80), buffer_size=1 << 20))
    rows = dict(line.split("\t", 1) for line in z.read("line_index.tsv").decode("utf-8").splitlines() if "\t" in line)
    by = {}
    for name in sorted(rows): by.setdefault(name.split("_")[1], []).append(name)
    picked, k = [], 0
    while len(picked) < count and any(k < len(v) for v in by.values()):
        picked += [v[k] for _, v in sorted(by.items()) if k < len(v)][: count - len(picked)]; k += 1
    for name in picked:
        p = subprocess.run([os.environ.get("AUTOFLOW_FFMPEG", "ffmpeg"), "-hide_banner", "-nostdin", "-i", "pipe:0", "-ac", "1", "-ar", "16000",
                            "-f", "s16le", "pipe:1"], input=z.read(name + ".wav"), capture_output=True, check=True)
        s = array.array("h"); s.frombytes(p.stdout[: len(p.stdout) // 2 * 2])
        yield name, rows[name].strip(), s


os.makedirs(out, exist_ok=True)
refs = []
for lang in langs:
    cfg = LANGS[lang]
    rows = {}
    tsv = urllib.request.urlopen(BASE + cfg + f"/{split}.tsv", timeout=120).read().decode("utf-8")
    for r in csv.reader(io.StringIO(tsv), delimiter="\t", quoting=csv.QUOTE_NONE):
        if len(r) >= 3: rows[r[1]] = (r[0], r[2].strip().strip('"').replace('""', '"'))
    os.makedirs(os.path.join(out, lang), exist_ok=True)
    seen, got = set(), 0
    with urllib.request.urlopen(BASE + cfg + f"/audio/{split}.tar.gz", timeout=300) as resp:
        with tarfile.open(fileobj=resp, mode="r|gz") as tar:
            for m in tar:
                name = os.path.basename(m.name)
                if not m.isfile() or name not in rows or rows[name][0] in seen: continue
                data = tar.extractfile(m).read()
                # FLEURS wavs are 32-bit float (format 3) or 16-bit PCM, mono 16 kHz.
                fmt = int.from_bytes(data[20:22], "little"); ch = int.from_bytes(data[22:24], "little")
                rate = int.from_bytes(data[24:28], "little"); bits = int.from_bytes(data[34:36], "little")
                p = 12; pcm = None
                while p + 8 <= len(data):
                    cid, size = data[p:p + 4], int.from_bytes(data[p + 4:p + 8], "little")
                    if cid == b"data": pcm = data[p + 8:p + 8 + size]; break
                    p += 8 + size + (size & 1)
                if pcm is None or ch != 1 or rate != 16000: continue
                if fmt == 3 and bits == 32:
                    f = array.array("f"); f.frombytes(pcm[: len(pcm) // 4 * 4])
                    s = array.array("h", (max(-32768, min(32767, int(x * 32767))) for x in f))
                elif fmt == 1 and bits == 16:
                    s = array.array("h"); s.frombytes(pcm[: len(pcm) // 2 * 2])
                else: continue
                file = os.path.join(lang, name)
                with wave.open(os.path.join(out, file), "wb") as w:
                    w.setnchannels(1); w.setsampwidth(2); w.setframerate(16000); w.writeframes(s.tobytes())
                seen.add(rows[name][0]); got += 1
                key = file.replace(os.sep, "/")
                if split == "test" and key not in checked and lang != "my": print("::warning::no checked start for", key, flush=True)
                start = checked.get(key)
                refs.append({"lang": lang, "id": rows[name][0], "file": file, "text": rows[name][1], "onsetMs": start if start is not None else onset_ms(s)})
                if got >= n: break
    print(lang, got, "clips", flush=True)
    if got < n: sys.exit(f"{lang}: only {got} clips")
    if lang == "my" and split == "test":
        for name, text, s in slr80(n):
            file = os.path.join(lang, "slr80-" + name + ".wav")
            with wave.open(os.path.join(out, file), "wb") as w:
                w.setnchannels(1); w.setsampwidth(2); w.setframerate(16000); w.writeframes(s.tobytes())
            refs.append({"lang": lang, "id": "slr80-" + name, "file": file, "text": text, "onsetMs": onset_ms(s)})
        print("my OpenSLR 80:", n, "clips", flush=True)
json.dump(refs, open(os.path.join(out, "refs.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)
