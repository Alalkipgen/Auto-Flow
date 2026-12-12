# Qwen3-ASR on the device — the Balanced and Best speech choices

Two larger speech models for Chinese, English, Japanese and Korean on the pinned engine (sherpa-onnx 2.0.1, its
Qwen3-ASR model family), beside SenseVoice: Qwen3-ASR 0.6B and Qwen3-ASR 1.7B (Qwen, Apache-2.0). Both are choices
after Gemini, never a default (each downloads more than 500 MB). Bars fixed before the runs.

## Qwen3-ASR 0.6B — gate

- Files: the engine's own int8 release build (`sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25`, the
  [Wasser1462/Qwen3-ASR-onnx](https://github.com/Wasser1462/Qwen3-ASR-onnx) export), mirrored on `models-1`: conv
  frontend, encoder and decoder (≈ 983 MB) and the tokenizer (≈ 4.5 MB). Lines are timed by the VAD, as with SenseVoice.
- Run: the live workflow's `asr-bench` suite with `model = qwen3-asr-0.6b` — `OnDeviceAsrBenchTest` through the app
  pipeline, Gemini on the same clips (`AsrBenchLiveTest`).

| Check | Bar |
|---|---|
| Test set | FLEURS test, the first 25 distinct sentences per language — the clips of the other speech gates ([on-device-asr.md](on-device-asr.md)) |
| Accuracy | Number-free error (en by word, zh / ja / ko by character) ≤ Gemini + 3 points on the same clips → ✅ choice; ≤ twice the allowed error → ⚠ choice; else not offered |
| Timing | A line within ±300 ms of the clip's speech start: ≥ 90 % (✅), ≥ 75 % (⚠) |
| Silence and music | 2 min of silence + 2 min of music → no text |
| Stability | 60 min of sound (six passes of Tears of Steel's 10 min) with one engine, no crash or out-of-memory |
| Memory | Peak memory recorded; ≤ 3 GB → Android and Desktop, above → Desktop only |
| Speed | 10 min of sound timed on the runner |
| Dominance | A language where another offered model is as good or better on accuracy, size and speed is not offered |

## Qwen3-ASR 1.7B — load check, then the same gate

- Export: Qwen/Qwen3-ASR-1.7B (revision `7278e1e7`) with the same export scripts as the 0.6B build (revision
  `0829a577`, `--max-total-len 512`, int8 dynamic quantization), run once on a Linux machine (CPU, torch 2.8.0,
  qwen-asr 0.0.6), checked with `tools/qwen3-asr-export-check.py`:
  1. `python3 tools/asr-bench-clips.py clips 5 dev en,zh,ja,ko` — the 20 FLEURS dev clips.
  2. `tools/qwen3-asr-export-check.py ref <checkpoint> clips ref.json` — the original model.
  3. `export_qwen3_asr_onnx.py --model <checkpoint> --outdir out --device cpu --max-total-len 512`, then the tokenizer
     files beside it in `out/tokenizer`. The script's own int8 step loads the whole float32 decoder (8.1 GB) and ran
     out of memory, so the decoder is quantized with `tools/qwen3-asr-quantize.py out/decoder.onnx
     out/decoder.int8.onnx` (8-bit weights per block of 32 with block-wise activations, the tied embedding stored
     once; one 1.85 GiB file); the conv frontend and the encoder are the script's.
  4. `tools/qwen3-asr-export-check.py engine out clips engine.json`, then `verdict clips ref.json engine.json`.
- Load check (bar fixed before the run): sherpa-onnx 2.0.1's Python wheel loads the export, hears text in each of 20
  FLEURS dev clips (5 per language), and its error over them is at most 1 point above the original model's
  (transformers, float32) on the same clips. Pass → the files go onto `models-1` and the gate above runs with
  `model = qwen3-asr-1.7b`. Fail → Whisper Large-v3 int8 (the engine's release build) takes the Best slot on Desktop,
  judged by the same gate.

## Results

### Qwen3-ASR 0.6B — gate run [48913255275](https://github.com/Alalkipgen/Auto-Flow/actions/runs/48913255275) (2026-12-12)

The run before it (48910471649) heard the same numbers on the device, but the first Gemini key was at its usage
limit, so it had no baseline; this run used the second key.

| Language | Unit | Qwen3-ASR 0.6B (number-free) | Gemini (number-free) | Bar | Timing ±300 ms | Verdict | Offered |
|---|---|---|---|---|---|---|---|
| en | WER | 5.1 % | 3.8 % | 6.8 % | 20 / 25 (80 %) | ⚠ (timing under 90 %) | No — Parakeet (4.7 %, timing 24 / 25, 661 MB, faster) beats it on accuracy, size and speed |
| zh | CER | 7.2 % | 7.9 % | 10.9 % | 25 / 25 | ✅ | **Yes**, a choice after Gemini beside SenseVoice (9.3 %, the default) |
| ja | CER | 12.7 % | 3.5 % | 6.5 % | 23 / 25 | ⚠ (within the floor, 13.0 %) | No — SenseVoice (8.8 %, 240 MB, faster) beats it on accuracy, size and speed |
| ko | CER | 5.9 % | 2.8 % | 5.8 % | 25 / 25 | ⚠ (0.1 point over the bar) | **Yes**, a labeled choice after Gemini beside SenseVoice (9.2 %, ⚠) |

- Speed: 10 min of sound in 52 s on the runner (4 cores, 2 threads); phone ≤ 5 min: PHONE_PENDING, as for the other
  speech models.
- 60 min: 6 / 6 passes of 10 min with one engine, no crash, peak RSS **2513 MB** → Android and Desktop (≤ 3 GB).
- 2 min of silence + 2 min of music: no text.
- Film (information): 22 / 76 Tears of Steel cue starts with a line within ±300 ms.
- In `config/models.json`: `gate` zh `pass`, ko `below`, with each score in `bench` and `peakRamMb` 2513. The
  Transcribe and Quick cards show one chip per speech model where a language has more than one, smallest first
  (Light, then Best; Balanced in between when there are three); SenseVoice stays the Chinese default.

### Qwen3-ASR 1.7B — load check (2026-12-12)

| Decoder int8 | Original model (float32) | int8 export on sherpa-onnx 2.0.1 | Same text | Empty | Verdict |
|---|---|---|---|---|---|
| Per-column weights, activations per tensor (the pattern `quantize_dynamic` writes) | 11.1 % | 13.8 % | 9 / 20 | 0 | ✗ (2.7 points above) |
| `tools/qwen3-asr-quantize.py`: weights and activations per block of 32 | 11.1 % | **11.0 %** | 17 / 20 | 0 | **✅** |

- The error is over the 20 dev clips, all languages together (en by word, zh / ja / ko by character), as the check's
  bar is written. The first decoder misheard Japanese words (車椅子 → クルマイス); the second matches the original
  model on 17 clips and differs by punctuation or spacing on the others.
- On the Linux machine (2 cores, 4 GB of memory and swap): engine load 10.0 s, peak RSS 3944 MB — the machine's
  memory, not the model's; the gate run measures it.
- Files on `models-1`: `qwen3-asr-1.7b.conv-frontend.onnx` (48 MB), `qwen3-asr-1.7b.encoder.int8.onnx` (314 MB),
  `qwen3-asr-1.7b.decoder.int8.onnx` (1.99 GB); the tokenizer files are the 0.6B build's (same hashes). In
  `config/models.json` as `qwen3-asr-1.7b`.

### Qwen3-ASR 1.7B — gate run [48923507378](https://github.com/Alalkipgen/Auto-Flow/actions/runs/48923507378) (2026-12-12)

| Language | Unit | Qwen3-ASR 1.7B (number-free) | Gemini (number-free) | Bar | Timing ±300 ms | Verdict | Offered |
|---|---|---|---|---|---|---|---|
| en | WER | 3.2 % | 3.8 % | 6.8 % | 20 / 25 (80 %) | ⚠ (timing under 90 %, within the floor) | **Yes**, a labeled choice — the fewest wrong words of the three, so Parakeet (4.7 %, 24 / 25) does not beat it on accuracy |
| zh | CER | 6.9 % | 9.8 % | 12.8 % | 25 / 25 | ✅ | **Yes**, a choice after Gemini |
| ja | CER | 5.8 % | 3.3 % | 6.3 % | 23 / 25 (92 %) | ✅ | **Yes**, a choice after Gemini beside SenseVoice (8.8 %, ⚠) |
| ko | CER | 5.1 % | 2.7 % | 5.7 % | 25 / 25 | ✅ | **Yes**, a choice after Gemini |

- Raw error (with numbers): en 5.0 %, zh 9.7 %, ja 6.1 %, ko 5.0 % (Gemini 4.4 %, 9.4 %, 3.3 %, 2.7 %).
- Speed: 10 min of sound in 177 s on the runner (4 cores, 2 threads) — about 3 min per 10 min; phone: PHONE_PENDING.
- 60 min: 6 / 6 passes of 10 min with one engine, no crash, peak RSS **4750 MB** → above 3 GB, so **Desktop only**:
  the Android app does not list it (`OnDeviceModel.ANDROID_MAX_PEAK_MB`).
- 2 min of silence + 2 min of music: no text.
- Film (information): 21 / 76 Tears of Steel cue starts with a line within ±300 ms.
- The job's red mark came from the Gemini thinking A/B check in the same suite (`AsrBenchLiveTest.thinkingAb`, an
  information table), not from this gate.
- In `config/models.json`: `gate` zh, ja and ko `pass`, en `below`, each score in `bench`, `peakRamMb` 4750 and
  `minutesPer10Min` 2.96. On Desktop each of the four languages now has three on-device options at most: Chinese
  and Korean SenseVoice, Qwen3-ASR 0.6B and 1.7B; English SenseVoice, Parakeet and 1.7B; Japanese SenseVoice and 1.7B.
  Whisper Large-v3 (the fallback) is not needed.
