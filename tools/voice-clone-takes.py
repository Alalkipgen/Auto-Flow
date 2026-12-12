#!/usr/bin/env python3
"""The voice clone gate's takes (docs/perf/voice-clone.md), no AI calls; the live test scores them
(NaraMiniBenchLiveTest with `gate: clone`). Run from the repository root; ffmpeg on the PATH.

  refs <wav-dir> <line-index.tsv> <out> <speaker>...   reference voices from OpenSLR 80 (CC BY-SA 4.0): per speaker
                                                       <speaker>.wav (20-30 s of its first lines) and other single
                                                       lines same-<speaker>-<k>.wav (the same speaker's real clips);
                                                       <speaker>.lines lists the reference's lines (seconds, transcript)
                                                       and 24k/<speaker>.wav is the reference at 24 kHz (icl mode)
  takes <llama-tts> <model> <mmproj> <refs> <out>      the 25 gate lines in each reference voice: <out>/takes/clone-
                                                       <speaker>-<n>.wav and <out>/nara-mini.json (seconds of sound,
                                                       seconds taken, peak memory)
  stability <llama-tts> <model> <mmproj> <ref> <json> <build>
                                                       the lines again and again until 10 minutes of sound, one
                                                       program run per line as in the app; crashes and peak memory
  match <out> <refs> <speaker-model.onnx> <edge-dir>   speaker-embedding cosines to each reference: its takes, the same
                                                       speaker's real clips, the Edge voices (<edge-dir>/<name>-<n>.mp3)
  merge <out> <stability.json>...                      the CPU builds' 10 minutes into nara-mini.json (and the takes
                                                       levelled, if an earlier run left them raw)

CLONE_PROGRAM=qwen-tts runs qwentts.cpp's program with Howard's talker and codec in place of llama-tts with VoxCPM2's
model and mmproj; CLONE_MODE=icl gives it the reference's transcript too (Howard's own way to clone: a short recording and
its exact words), else it clones from the reference's x-vector alone. CLONE_CONTEXT (llama-tts's `-c`, 2048 by default) and CLONE_REF_SEC (`6-10`: each reference cut at its last pause
between 6 and 10 s, or in icl mode after its last whole line within 10 s; the whole reference by default) measure shorter settings; each take records the share of its
time spent loading the model. CLONE_SPOKEN (a file, one line per gate line) gives the clone the lines as the app speaks
them, with a frame cap per take and one more try for a take that reaches it.

Every take is levelled as the app levels a clone take: to its voice's median loudness (kept within LUFS_RANGE),
limited to LIMIT_DB (sample peak) and ended with TAIL_SEC of silence; the model's own takes peak near 0 dBFS, vary by
up to 4 LU and may stop on the last sample.
"""
import glob, json, os, re, resource, shutil, subprocess, sys, time, wave

# tools/ci-ffmpeg.sh adds its ffmpeg to PATH only for the steps after its own, so look there too.
FFMPEG = shutil.which("ffmpeg") or next((p for p in [os.path.join(os.environ.get("RUNNER_TEMP", "/tmp"), "ffmpeg-static", "ffmpeg")]
                                         if os.access(p, os.X_OK)), "ffmpeg")

STABILITY_SEC = 600
LIMIT_DB = -2.5
LUFS_RANGE = (-20.0, -14.0)
TAIL_SEC = 0.15
SEED = "42"
# The program's context (`-c`) and the reference length: the app's settings by default; a run file's `context = 1024`
# and `ref = 6-10` (seconds) measure the short settings that may fit a phone.
CONTEXT = os.environ.get("CLONE_CONTEXT") or "2048"
REF_SEC = tuple(float(x) for x in os.environ["CLONE_REF_SEC"].split("-")) if os.environ.get("CLONE_REF_SEC") else None
ICL = os.environ.get("CLONE_MODE") == "icl"
# qwen-tts's frame limit (12.5 a second) without CLONE_SPOKEN: far above a gate line.
MAX_FRAMES = "1500"


def lines(path):
    return [l.strip() for l in open(path, encoding="utf-8") if l.strip() and not l.startswith("#")]


TEXTS = lines("docs/perf/voice-bench/sentences.my.txt") + lines("docs/perf/voice-bench/tts-lines.my.txt")
# CLONE_SPOKEN: the same lines as the app speaks them to the clone (numbers read as words: Howard babbles on, or
# falls silent at, Burmese digits); each take then also gets a frame cap from its length (FRAMES_BASE + FRAMES_PER_CHAR
# per letter, about 2.5 times a normal take), and a take that reaches the cap is made once more with the next seed.
SPOKEN = lines(os.environ["CLONE_SPOKEN"]) if os.environ.get("CLONE_SPOKEN") else None
assert SPOKEN is None or len(SPOKEN) == len(TEXTS), "CLONE_SPOKEN has one line per gate line"
FRAMES_BASE, FRAMES_PER_CHAR = 40, 3
RETRIES = []  # (take, seconds) for each take made again


def ff(*args):
    subprocess.run([FFMPEG, "-nostdin", "-loglevel", "error", "-y", *args], check=True)


def seconds(path):
    with wave.open(path) as w:
        return w.getnframes() / w.getframerate()


def threads():
    return str(os.cpu_count() or 2)


LOADS = []  # seconds each program run spent loading the model (llama.cpp's "load time"), for the load share
# The program: llama.cpp's llama-tts (VoxCPM2: model + mmproj) or qwentts.cpp's qwen-tts (Howard: talker + codec, the
# reference as 24 kHz mono, its x-vector only; Howard's own sampling settings).
PROGRAM = os.environ.get("CLONE_PROGRAM") or "llama-tts"


def ref24k(ref):
    """[ref] as 24 kHz mono, beside the takes' temporary files (never in the references' folder, which is read again)."""
    d = os.path.join(os.environ.get("RUNNER_TEMP", "/tmp"), "ref24k"); os.makedirs(d, exist_ok=True)
    out = os.path.join(d, os.path.basename(ref))
    if not os.path.isfile(out):
        ff("-i", ref, "-ac", "1", "-ar", "24000", "-c:a", "pcm_s16le", out)
    return out


def spoken(text):
    """[text] as the clone is given it: its CLONE_SPOKEN line, else itself."""
    return SPOKEN[TEXTS.index(text)] if SPOKEN else text


def max_frames(text):
    return FRAMES_BASE + FRAMES_PER_CHAR * len(text.replace(" ", "")) if SPOKEN else int(MAX_FRAMES)


def command(tts, model, mmproj, ref, text, raw, seed=SEED):
    if PROGRAM == "qwen-tts":
        icl = ["--ref-text", ref[:-4] + ".text"] if ICL else []
        return [tts, "--model", model, "--codec", mmproj, "--ref-wav", ref24k(ref), *icl, "--lang", "auto", "--seed", seed,
                "--temp", "0.65", "--top-p", "0.90", "--sub-temp", "0.15", "--max-new", str(max_frames(text)), "-o", raw], text
    return [tts, "-m", model, "-mm", mmproj, "--tts-speaker-file", ref, "-p", text, "-o", raw,
            "-c", CONTEXT, "-t", threads(), "--seed", SEED], None


def speak(tts, model, mmproj, ref, text, out):
    """One program run, as the app runs it (a second one when a capped take reached its cap); the take as 24 kHz 16-bit
    mono. Returns (seconds taken, error)."""
    raw = out + ".raw.wav"
    text = spoken(text)
    t0 = time.time()
    cmd, stdin = command(tts, model, mmproj, ref, text, raw)
    p = subprocess.run(cmd, input=stdin, capture_output=True, text=True)
    if SPOKEN and PROGRAM == "qwen-tts" and p.returncode == 0 and os.path.isfile(raw) and seconds(raw) >= max_frames(text) / 12.5 - 0.5:
        RETRIES.append((os.path.basename(out), round(seconds(raw), 1)))
        cmd, stdin = command(tts, model, mmproj, ref, text, raw, str(int(SEED) + 1))
        p = subprocess.run(cmd, input=stdin, capture_output=True, text=True)
    took = time.time() - t0
    load = re.search(r"load time\s*=\s*([0-9.]+) ms", p.stderr or "")
    if load: LOADS.append(float(load.group(1)) / 1000)
    if p.returncode != 0 or not os.path.isfile(raw):
        return took, f"exit {p.returncode}: {(p.stderr or '')[-300:]}"
    ff("-i", raw, "-ac", "1", "-ar", "24000", "-c:a", "pcm_s16le", out)
    os.remove(raw)
    return took, None


def short_ref(ref, out_dir):
    """[ref] cut to REF_SEC (lo-hi seconds) at the last pause inside that span (ffmpeg silencedetect), else at hi;
    [ref] itself when no REF_SEC is set. In icl mode the cut falls after a whole line (the first line at least) and
    <ref>.text beside it holds the kept lines' transcript."""
    if ICL:
        return icl_ref(ref, out_dir)
    if not REF_SEC:
        return ref
    lo, hi = REF_SEC
    out = os.path.join(out_dir, "short-" + os.path.basename(ref))
    if os.path.isfile(out):
        return out
    p = subprocess.run([FFMPEG, "-nostdin", "-i", ref, "-af", "silencedetect=noise=-35dB:d=0.2", "-f", "null", "-"],
                       capture_output=True, text=True)
    starts = [float(x) for x in re.findall(r"silence_start: ([0-9.]+)", p.stderr)]
    ends = [float(x) for x in re.findall(r"silence_end: ([0-9.]+)", p.stderr)]
    mids = [(a + b) / 2 for a, b in zip(starts, ends) if lo <= (a + b) / 2 <= hi]
    os.makedirs(out_dir, exist_ok=True)
    ff("-i", ref, "-t", f"{max(mids) if mids else hi:.2f}", "-c:a", "pcm_s16le", out)
    return out


def unspaced(text):
    """Burmese words joined as Burmese is written (OpenSLR 80 spaces its words apart); spaces beside other scripts stay."""
    return re.sub(r"(?<=[\u1000-\u109f]) (?=[\u1000-\u109f])", "", text)


def icl_ref(ref, out_dir):
    """[ref] with its transcript beside it (<name>.text), cut after its last whole line within REF_SEC's upper end; from
    the 24 kHz copy when there is one (a 16 kHz reference's missing top end made Howard's takes run long or silent)."""
    rows = [l.rstrip("\n").split("\t", 1) for l in open(ref[:-4] + ".lines", encoding="utf-8") if l.strip()]
    keep, total = [], 0.0
    for sec, text in rows:
        if REF_SEC and keep and total + float(sec) > REF_SEC[1]:
            break
        keep.append(text); total += float(sec)
    out = os.path.join(out_dir, ("short-" if len(keep) < len(rows) else "icl-") + os.path.basename(ref))
    os.makedirs(out_dir, exist_ok=True)
    if not os.path.isfile(out):
        wide = os.path.join(os.path.dirname(ref), "24k", os.path.basename(ref))
        ff("-i", wide if os.path.isfile(wide) else ref, "-t", f"{total:.3f}", "-c:a", "pcm_s16le", out)
        open(out[:-4] + ".text", "w", encoding="utf-8").write(" ".join(unspaced(t) for t in keep) + "\n")
    return out


def load_share(took):
    """The share of the programs' time spent loading, and the mean load in seconds (None when not printed)."""
    if not LOADS or not took:
        return None, None
    return round(sum(LOADS) / took, 2), round(sum(LOADS) / len(LOADS), 1)


def loudness(path):
    """Integrated loudness (LUFS) of a take, by ffmpeg's EBU R128 meter."""
    p = subprocess.run([FFMPEG, "-nostdin", "-hide_banner", "-i", path, "-af", "ebur128", "-f", "null", "-"], capture_output=True, text=True)
    vals = [l.split("I:")[1].split("LUFS")[0] for l in p.stderr.splitlines() if l.strip().startswith("I:") and "LUFS" in l]
    return float(vals[-1]) if vals else None


def level(out):
    """Levels every take in <out>/takes as the app levels a clone take (see the top); once (nara-mini.json says so)."""
    path = os.path.join(out, "nara-mini.json")
    report = json.load(open(path, encoding="utf-8"))
    if report.get("levelled"):
        return
    for v in report["voices"]:
        files = sorted(glob.glob(os.path.join(out, "takes", f"{v}-*.wav")))
        lufs = {f: loudness(f) for f in files}
        known = sorted(x for x in lufs.values() if x is not None and x > -70)
        if not known:
            continue
        target = min(max(known[len(known) // 2], LUFS_RANGE[0]), LUFS_RANGE[1])
        for f in files:
            gain = target - lufs[f] if lufs[f] is not None and lufs[f] > -70 else 0.0
            tmp = f + ".level.wav"
            ff("-i", f, "-af", f"volume={gain:.2f}dB,alimiter=limit={10 ** (LIMIT_DB / 20):.4f}:level=0:attack=1:release=50,"
               f"apad=pad_dur={TAIL_SEC}", "-ac", "1", "-ar", "24000", "-c:a", "pcm_s16le", tmp)
            os.replace(tmp, f)
        print(v, f"levelled {len(files)} takes to {target:.1f} LUFS", flush=True)
    report["levelled"] = {"limitDb": LIMIT_DB, "tailSec": TAIL_SEC, "lufsRange": list(LUFS_RANGE)}
    json.dump(report, open(path, "w", encoding="utf-8"), ensure_ascii=False, indent=1)


def peak_mb():
    return round(resource.getrusage(resource.RUSAGE_CHILDREN).ru_maxrss / 1024)


def refs(wavs, index, out, speakers):
    os.makedirs(out, exist_ok=True)
    said = dict(l.rstrip("\n").split("\t", 1) for l in open(index, encoding="utf-8") if l.strip())
    ids = list(said)
    for spk in speakers:
        mine = [i for i in ids if i.split("_")[1] == spk]
        parts, total, k = [], 0.0, 0
        for i in mine:
            f = os.path.join(wavs, i + ".wav")
            if not os.path.isfile(f):
                continue
            d = seconds(f)
            if total + d <= 30 or total < 20:
                parts.append(f); total += d
                if total >= 20:
                    break
        listing = os.path.join(out, spk + ".txt")
        with open(listing, "w") as w:
            w.writelines(f"file '{os.path.abspath(f)}'\n" for f in parts)
        ff("-f", "concat", "-safe", "0", "-i", listing, "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le", os.path.join(out, spk + ".wav"))
        os.makedirs(os.path.join(out, "24k"), exist_ok=True)
        ff("-f", "concat", "-safe", "0", "-i", listing, "-ac", "1", "-ar", "24000", "-c:a", "pcm_s16le", os.path.join(out, "24k", spk + ".wav"))
        os.remove(listing)
        with open(os.path.join(out, spk + ".lines"), "w", encoding="utf-8") as w:
            w.writelines(f"{seconds(f):.3f}\t{said[os.path.basename(f)[:-4]].strip()}\n" for f in parts)
        rest = [i for i in mine if os.path.join(wavs, i + ".wav") not in parts and os.path.isfile(os.path.join(wavs, i + ".wav"))]
        for i in rest[:5]:
            k += 1
            ff("-i", os.path.join(wavs, i + ".wav"), "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le", os.path.join(out, f"same-{spk}-{k}.wav"))
        print(spk, f"reference {total:.1f} s from {len(parts)} lines, {k} other lines", flush=True)


def takes(tts, model, mmproj, ref_dir, out):
    os.makedirs(os.path.join(out, "takes"), exist_ok=True)
    report = {"gate": "clone", "engine": os.environ.get("CLONE_ENGINE", "llama.cpp"), "model": os.environ.get("CLONE_MODEL", os.path.basename(model)),
              "threads": int(threads()), "cores": os.cpu_count(), "lines": len(TEXTS), "context": int(CONTEXT), "voices": {}}
    for full in sorted(glob.glob(os.path.join(ref_dir, "[0-9]*.wav"))):
        v = "clone-" + os.path.basename(full)[:-4]
        ref = short_ref(full, os.path.join(out, "refs"))
        LOADS.clear()
        r = {"refSec": round(seconds(ref), 1), "audioSec": 0.0, "synthSec": 0.0, "failed": []}
        for n, text in enumerate(TEXTS, 1):
            f = os.path.join(out, "takes", f"{v}-{n}.wav")
            took, error = speak(tts, model, mmproj, ref, text, f)
            r["synthSec"] += took
            if error:
                r["failed"].append(n); print(v, n, error, flush=True); continue
            r["audioSec"] += seconds(f)
            print(v, n, f"{seconds(f):.1f} s in {took:.1f} s", flush=True)
        r["audioSec"], r["synthSec"] = round(r["audioSec"], 1), round(r["synthSec"], 1)
        r["rtf"] = round(r["synthSec"] / r["audioSec"], 2) if r["audioSec"] else None
        r["peakRssMb"] = peak_mb()
        r["loadShare"], r["loadSec"] = load_share(r["synthSec"])
        r["retried"] = [t for t, _ in RETRIES if t.startswith(v + "-")]
        report["voices"][v] = r
    json.dump(report, open(os.path.join(out, "nara-mini.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    level(out)
    print(json.dumps(report["voices"]), flush=True)


def stability(tts, model, mmproj, ref, out_json, build):
    made, took, runs, failed, t0 = 0.0, 0.0, 0, [], time.time()
    tmp = out_json + ".take.wav"
    ref = short_ref(ref, os.path.dirname(os.path.abspath(out_json)))
    while made < STABILITY_SEC and len(failed) < 3:
        for text in TEXTS:
            t, error = speak(tts, model, mmproj, ref, text, tmp)
            runs += 1; took += t
            if error:
                failed.append(error); print(build, "failed:", error, flush=True)
            else:
                made += seconds(tmp)
            if made >= STABILITY_SEC or len(failed) >= 3:
                break
    r = {"build": build, "ok": not failed, "audioSec": round(made, 1), "runs": runs, "wallSec": round(time.time() - t0, 1),
         "rtf": round(took / made, 2) if made else None, "peakRssMb": peak_mb(), "failed": failed[:3],
         "context": int(CONTEXT), "refSec": round(seconds(ref), 1), "loadShare": load_share(took)[0], "retried": len(RETRIES)}
    json.dump(r, open(out_json, "w"), indent=1)
    print(json.dumps(r), flush=True)


def match(out, ref_dir, model, edge_dir):
    import numpy as np
    import sherpa_onnx
    ex = sherpa_onnx.SpeakerEmbeddingExtractor(sherpa_onnx.SpeakerEmbeddingExtractorConfig(model=model, num_threads=int(threads())))

    def emb(path):
        tmp = path + ".16k.wav"
        ff("-i", path, "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le", tmp)
        with wave.open(tmp) as w:
            x = np.frombuffer(w.readframes(w.getnframes()), dtype="<i2").astype(np.float32) / 32768
        os.remove(tmp)
        s = ex.create_stream(); s.accept_waveform(16000, x); s.input_finished()
        e = np.array(ex.compute(s)); return e / np.linalg.norm(e)

    def mean(xs):
        return round(float(sum(xs) / len(xs)), 4) if xs else None

    report = json.load(open(os.path.join(out, "nara-mini.json"), encoding="utf-8"))
    edge = [emb(f) for f in sorted(glob.glob(os.path.join(edge_dir, "*.mp3")))]
    report["match"] = {}
    for v in report["voices"]:
        spk = v[len("clone-"):]
        ref = emb(os.path.join(ref_dir, spk + ".wav"))
        mine = [emb(f) for f in sorted(glob.glob(os.path.join(out, "takes", f"{v}-*.wav")))]
        same = [emb(f) for f in sorted(glob.glob(os.path.join(ref_dir, f"same-{spk}-*.wav")))]
        report["match"][v] = {"take": mean([float(ref @ e) for e in mine]), "same": mean([float(ref @ e) for e in same]),
                              "different": mean([float(ref @ e) for e in edge]), "takes": len(mine), "sameClips": len(same), "edgeTakes": len(edge)}
    json.dump(report, open(os.path.join(out, "nara-mini.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    print(json.dumps(report["match"]), flush=True)


def merge(out, files):
    level(out)
    report = json.load(open(os.path.join(out, "nara-mini.json"), encoding="utf-8"))
    builds = [json.load(open(f)) for f in files]
    report["stability"] = {"ok": bool(builds) and all(b["ok"] for b in builds), "audioSec": min((b["audioSec"] for b in builds), default=0.0),
                           "builds": builds}
    json.dump(report, open(os.path.join(out, "nara-mini.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    print(json.dumps(report["stability"]), flush=True)


if __name__ == "__main__":
    cmd, a = sys.argv[1], sys.argv[2:]
    if cmd == "refs": refs(a[0], a[1], a[2], a[3:])
    elif cmd == "takes": takes(*a[:5])
    elif cmd == "stability": stability(*a[:6])
    elif cmd == "match": match(*a[:4])
    elif cmd == "merge": merge(a[0], a[1:])
    else: sys.exit(__doc__)
