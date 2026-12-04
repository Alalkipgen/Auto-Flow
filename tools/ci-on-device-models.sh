#!/usr/bin/env bash
# D-206 (Phase 15 F3b): fetch the on-device models pinned in config/models.json (from this repo's models-1 mirror; the
# speech pair, F4b the OCR model, F3d the separation model) and the upstream SenseVoice test clips into $1, checking
# every model file's size and SHA-256. Linux and Windows (Git Bash).
set -euo pipefail
dir="${1:?usage: ci-on-device-models.sh <dir>}"
mkdir -p "$dir/test_wavs"
py=$(command -v python3 || command -v python)
"$py" - "$dir" <<'PY'
import hashlib, json, os, sys, urllib.request
out = sys.argv[1]
cfg = json.load(open("config/models.json", encoding="utf-8"))["onDevice"]
for m in cfg["models"]:
    for f in m["files"]:
        path = os.path.join(out, f["name"])
        ok = os.path.isfile(path) and os.path.getsize(path) == f["bytes"]
        if ok:
            h = hashlib.sha256()
            with open(path, "rb") as r:
                for b in iter(lambda: r.read(1 << 20), b""): h.update(b)
            ok = h.hexdigest() == f["sha256"].lower()
        if not ok:
            print("fetch", f["url"], flush=True)
            h = hashlib.sha256()
            with urllib.request.urlopen(f["url"], timeout=120) as r, open(path + ".part", "wb") as w:
                for b in iter(lambda: r.read(1 << 20), b""): h.update(b); w.write(b)
            if os.path.getsize(path + ".part") != f["bytes"] or h.hexdigest() != f["sha256"].lower():
                sys.exit(f"{f['name']}: wrong size or SHA-256")
            os.replace(path + ".part", path)
        print("ok", f["name"], f["bytes"])
base = "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/test_wavs/"
for lang in ("en", "zh", "ja", "ko"):
    path = os.path.join(out, "test_wavs", lang + ".wav")
    if not os.path.isfile(path):
        urllib.request.urlretrieve(base + lang + ".wav", path)
    print("ok test_wavs/" + lang + ".wav", os.path.getsize(path))
PY
