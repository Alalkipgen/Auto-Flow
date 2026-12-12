#!/usr/bin/env bash
# Fetch the on-device models pinned in config/models.json (from this repo's models-1 mirror; the
# speech pair, the OCR model, the separation models; a large or not yet judged speech model only for the bench that names it) and the upstream SenseVoice test clips into $1, checking
# every file's size and SHA-256. Linux and Windows (Git Bash).
set -euo pipefail
dir="${1:?usage: ci-on-device-models.sh <dir>}"
mkdir -p "$dir/test_wavs"
py=$(command -v python3 || command -v python)
"$py" - "$dir" <<'PY'
import hashlib, json, os, sys, urllib.request
out = sys.argv[1]


def digest(path):
    h = hashlib.sha256()
    with open(path, "rb") as r:
        for b in iter(lambda: r.read(1 << 20), b""): h.update(b)
    return h.hexdigest()


def fetch(url, path, size, sha256):
    """Download to path.part, check size and SHA-256, then move into place; never leave a partial file."""
    if os.path.isfile(path) and os.path.getsize(path) == size and digest(path) == sha256.lower():
        return
    print("fetch", url, flush=True)
    part = path + ".part"
    try:
        with urllib.request.urlopen(url, timeout=120) as r, open(part, "wb") as w:
            for b in iter(lambda: r.read(1 << 20), b""): w.write(b)
        if os.path.getsize(part) != size or digest(part) != sha256.lower():
            sys.exit(f"{os.path.basename(path)}: wrong size or SHA-256")
        os.replace(part, path)
    finally:
        if os.path.exists(part): os.remove(part)


cfg = json.load(open("config/models.json", encoding="utf-8"))["onDevice"]
bench = os.environ.get("AUTOFLOW_ASR_MODEL", "")
for m in cfg["models"]:
    # A speech model over 700 MB, or one with no verdict yet, is fetched only for the bench that names it
    # (AUTOFLOW_ASR_MODEL); no CI test loads it.
    if m.get("task") == "asr" and m["id"] != bench and (sum(f["bytes"] for f in m["files"]) > 700_000_000 or not m.get("gate")):
        print("skip", m["id"], "(large or not yet judged, not the bench's model)")
        continue
    # The clone model (2 GB) and its program run only on a user's Desktop; no CI test loads them.
    if m.get("task") in ("clone", "program"):
        print("skip", m["id"], "(voice cloning, Desktop only)")
        continue
    for f in m["files"]:
        fetch(f["url"], os.path.join(out, f["name"]), f["bytes"], f["sha256"])
        print("ok", f["name"], f["bytes"])
# Upstream test clips, pinned like the models: a changed clip would change what the speech tests hear.
base = "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/test_wavs/"
clips = {
    "en": (228908, "eb1eb008904465b74c304aad8342e8c7d3c6e61ffe9f66adcaca9cf0f76a93f4"),
    "zh": (178988, "b77f1794fe374a0ba1ee1dc458bfaf9349496cbbfc32780c50ba3c5a7ad8e373"),
    "ja": (230444, "460bd8dccb0d2a5f4e29c628f837be4082d13defc64c3fc21dd1b6bb0e119095"),
    "ko": (147500, "0dc797a5c81ed30fc339d91f3da718ab02854e17ffa37cb93c4c039ac5c6bb9c"),
}
for lang, (size, sha256) in clips.items():
    fetch(base + lang + ".wav", os.path.join(out, "test_wavs", lang + ".wav"), size, sha256)
    print("ok test_wavs/" + lang + ".wav", size)
PY
