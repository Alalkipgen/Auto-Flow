#!/usr/bin/env python3
"""The load check of our Qwen3-ASR 1.7B export (docs/perf/on-device-asr-qwen3.md), run beside the export on one Linux machine.

  ref <checkpoint> <clips> <out.json>      the original model (qwen-asr, transformers, float32 on the CPU) on each clip
  engine <onnx dir> <clips> <out.json>     the int8 export on the pinned engine (sherpa-onnx's Python wheel, same version)
  verdict <clips> <ref.json> <engine.json> both scored against the clips' reference text; the load check's verdict

<clips> is a folder from tools/asr-bench-clips.py (refs.json + wav files). English is scored by word, Chinese, Japanese and
Korean by character, after lower case and with punctuation and spaces removed, the same way on both sides. Pass (fixed
before the run): the engine loads the export, hears text in every clip, and its error over the clips is at most 1 point
above the original model's — the int8 export keeps the model's accuracy."""
import json, os, re, resource, sys, time, unicodedata



def clips(d):
    return json.load(open(os.path.join(d, "refs.json"), encoding="utf-8"))


def clean(text):
    """The text the model means: no `language X<asr_text>` lead that a decoder may leave."""
    return re.sub(r"^\s*language\s+\w+\s*<asr_text>", "", text or "").strip()


def units(text, lang):
    t = unicodedata.normalize("NFKC", clean(text)).lower()
    t = "".join(c if not unicodedata.category(c).startswith(("P", "S")) else " " for c in t)
    return t.split() if lang == "en" else [c for c in t if not c.isspace()]


def edits(a, b):
    prev = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        cur = [i] + [0] * len(b)
        for j, y in enumerate(b, 1):
            cur[j] = min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (x != y))
        prev = cur
    return prev[-1]


def peak_mb():
    return resource.getrusage(resource.RUSAGE_SELF).ru_maxrss // 1024


def ref(checkpoint, d, out):
    import numpy, torch
    from qwen_asr import Qwen3ASRModel
    # Loaded in the checkpoint's own bf16, then each weight is written once as float32 and read back memory-mapped: the
    # float32 model (8 GB of weights) runs on a machine with less memory, the same numbers as a float32 load.
    model = Qwen3ASRModel.from_pretrained(checkpoint, dtype=torch.bfloat16, device_map="cpu", max_inference_batch_size=1, max_new_tokens=256)
    weights = out + ".weights"
    os.makedirs(weights, exist_ok=True)
    for name, p in model.model.named_parameters():
        f = os.path.join(weights, name + ".npy")
        if not os.path.exists(f):
            numpy.save(f, p.detach().float().numpy())
        p.data = torch.from_numpy(numpy.load(f, mmap_mode="c"))
    model.model.float()
    texts = {}
    for c in clips(d):
        r = model.transcribe(audio=os.path.join(d, c["file"]), language=None)  # the engine has no language setting either
        texts[c["id"]] = r[0].text
        print(c["lang"], c["id"], r[0].text, flush=True)
    json.dump({"texts": texts, "peakRssMb": peak_mb()}, open(out, "w", encoding="utf-8"), ensure_ascii=False, indent=1)


def engine(onnx_dir, d, out):
    import sherpa_onnx, soundfile
    p = lambda n: os.path.join(onnx_dir, n)
    t0 = time.time()
    rec = sherpa_onnx.OfflineRecognizer.from_qwen3_asr(conv_frontend=p("conv_frontend.onnx"), encoder=p("encoder.int8.onnx"),
                                                       decoder=p("decoder.int8.onnx"), tokenizer=p("tokenizer"), num_threads=4)
    load = time.time() - t0
    texts, audio, spent = {}, 0.0, 0.0
    for c in clips(d):
        s, sr = soundfile.read(os.path.join(d, c["file"]), dtype="float32")
        st = rec.create_stream(); st.accept_waveform(sr, s)
        t = time.time(); rec.decode_stream(st); spent += time.time() - t
        audio += len(s) / sr
        texts[c["id"]] = st.result.text
        print(c["lang"], c["id"], st.result.text, flush=True)
    json.dump({"engine": sherpa_onnx.__version__, "texts": texts, "loadSec": round(load, 1), "rtf": round(spent / audio, 3),
               "peakRssMb": peak_mb()}, open(out, "w", encoding="utf-8"), ensure_ascii=False, indent=1)


def verdict(d, ref_json, eng_json):
    r, e = json.load(open(ref_json, encoding="utf-8")), json.load(open(eng_json, encoding="utf-8"))
    rows, tot = [], {"ref": [0, 0], "eng": [0, 0]}
    same = empty = 0
    for c in clips(d):
        gold = units(c["text"], c["lang"])
        a, b = r["texts"].get(c["id"], ""), e["texts"].get(c["id"], "")
        empty += not units(b, c["lang"])
        same += units(a, c["lang"]) == units(b, c["lang"])
        for k, h in (("ref", a), ("eng", b)):
            tot[k][0] += edits(gold, units(h, c["lang"])); tot[k][1] += len(gold)
        rows.append(f"| {c['lang']} | {c['id']} | {clean(a)} | {clean(b)} |")
    er = {k: 100.0 * v[0] / max(v[1], 1) for k, v in tot.items()}
    ok = empty == 0 and er["eng"] <= er["ref"] + 1.0
    print(f"- Original model (float32): {er['ref']:.1f} % error · int8 export on sherpa-onnx {e.get('engine')}: {er['eng']:.1f} %")
    print(f"- Same text on {same} / {len(rows)} clips; empty: {empty}; engine load {e.get('loadSec')} s, real-time factor {e.get('rtf')}, peak {e.get('peakRssMb')} MB")
    print(f"- Load check: **{'PASS' if ok else 'FAIL'}**")
    print("\n| Lang | Clip | Original model | int8 export |\n|---|---|---|---|")
    print("\n".join(rows))
    return 0 if ok else 1


if __name__ == "__main__":
    cmd, *a = sys.argv[1:]
    sys.exit({"ref": ref, "engine": engine, "verdict": verdict}[cmd](*a) or 0)
