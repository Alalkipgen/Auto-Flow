#!/usr/bin/env python3
"""Pack llama.cpp's `llama-tts` and the libraries it loads from an official release archive into one flat zip, the
cloned voice's program (docs/perf/voice-clone.md); tools/models-mirror.sh runs it for a `llama-tts:<os>:<link>` source.

  llama-tts-pack.py <release archive> <linux-x64|windows-x64> <out.zip>

Linux: llama-tts and libllama / libllama-common / libmtmd / libggml / libggml-base under their sonames, every
libggml-cpu-* build (ggml picks the one this CPU runs) and LICENSE. Windows: llama-tts.exe, its DLLs, libomp.dll, every
ggml-cpu-* build, LICENSE-LLVM-OpenMP and LICENSE. Stored, not compressed, with fixed times and modes, so the same
archive always gives the same bytes (and SHA-256).
"""
import io, sys, tarfile, zipfile

LINUX = {"llama-tts": "llama-tts", "libllama.so.": "libllama.so.1", "libllama-common.so.": "libllama-common.so.1",
         "libmtmd.so.": "libmtmd.so.1", "libggml.so.": "libggml.so.1", "libggml-base.so.": "libggml-base.so.1", "LICENSE": "LICENSE"}
WINDOWS = ["llama-tts.exe", "llama-common.dll", "mtmd.dll", "llama.dll", "ggml.dll", "ggml-base.dll", "libomp.dll",
           "LICENSE-LLVM-OpenMP", "LICENSE"]


def members(archive):
    """name → bytes of every regular file in the archive (folders dropped; symlinks skipped — the real files are kept)."""
    out = {}
    if archive.endswith(".zip"):
        with zipfile.ZipFile(archive) as z:
            for i in z.infolist():
                if not i.is_dir(): out[i.filename.rsplit("/", 1)[-1]] = z.read(i)
    else:
        with tarfile.open(archive) as t:
            for m in t.getmembers():
                if m.isfile(): out[m.name.rsplit("/", 1)[-1]] = t.extractfile(m).read()
    return out


def pick(files, os_name):
    if os_name == "linux-x64":
        chosen = {}
        for prefix, name in LINUX.items():
            # The real library is the longest name with the prefix (libllama.so.1.1.1); llama-tts and LICENSE are exact.
            hits = sorted((n for n in files if (n == prefix if not prefix.endswith(".") else n.startswith(prefix))), key=len)
            if not hits: sys.exit(f"{prefix}: not in the archive")
            chosen[name] = files[hits[-1]]
        chosen.update({n: b for n, b in files.items() if n.startswith("libggml-cpu-") and n.endswith(".so")})
        return chosen
    if os_name == "windows-x64":
        chosen = {}
        for n in WINDOWS:
            if n not in files and n == "LICENSE": continue  # the Windows archive has none; the Linux one's is added by hand
            if n not in files: sys.exit(f"{n}: not in the archive")
            chosen[n] = files[n]
        chosen.update({n: b for n, b in files.items() if n.startswith("ggml-cpu-") and n.endswith(".dll")})
        return chosen
    sys.exit(f"unknown system {os_name}")


def write(chosen, out):
    with zipfile.ZipFile(out, "w", zipfile.ZIP_STORED) as z:
        for name in sorted(chosen):
            info = zipfile.ZipInfo(name, date_time=(2026, 12, 12, 0, 0, 0))
            info.external_attr = 0o755 << 16
            z.writestr(info, chosen[name])


if __name__ == "__main__":
    archive, os_name, out = sys.argv[1:4]
    chosen = pick(members(archive), os_name)
    if len(sys.argv) > 4:  # extra files: <name>=<path>
        for extra in sys.argv[4:]:
            name, path = extra.split("=", 1)
            chosen[name] = open(path, "rb").read()
    write(chosen, out)
    print(out, len(chosen), "files")
