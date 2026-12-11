# On-device speech for English, Japanese and Korean — candidate screen

The on-device speech gate failed for en / ja / ko with SenseVoice ([on-device-asr.md](on-device-asr.md)). This
screen picks which models are worth the gate run, on the same engine (sherpa-onnx 2.0.1) with no new native code.

## How (2026-12-11)

- Clips: the gate's own — FLEURS **test**, the first 25 distinct sentences per language
  (`tools/asr-bench-clips.py <dir> 25 test`).
- Score: `AsrScore` number-free (WER for en, CER for ja / ko), summed over the 25 clips.
- Whole clips, no VAD, greedy decoding, 2 threads on a 2 vCPU, 4 GB RAM Linux VM. Peak memory is the whole
  process. Script: `tools/asr-candidates-screen.py`.
- Calibration: SenseVoice scores 7.2 / 8.5 / 9.6 here against 7.6 / 8.8 / 9.2 in the gate run, so the screen is
  within about half a point of the app pipeline.

## Result

Bars are Gemini + 3 points from the gate run: en 5.3 % WER, ja 6.2 % CER, ko 5.9 % CER.

| Model (download) | en | ja | ko | Real-time factor | Peak memory |
|---|---|---|---|---|---|
| SenseVoice Small int8 (shipped, ≈ 230 MB) | 7.2 | 8.5 | 9.6 | 0.06 | 0.4–0.8 GB |
| Parakeet TDT 0.6B v2 int8 (661 MB, en) | **4.2** ✅ | — | — | 0.12 | 1.0 GB |
| Parakeet TDT-CTC 0.6B ja int8 (656 MB) | — | 7.6 | — | 0.11 | 1.0 GB |
| Zipformer Korean 2024-06-24 int8 (314 MB) | — | — | 42.6 | 0.03 | 0.4 GB |
| Qwen3-ASR 0.6B int8 (≈ 980 MB) | 5.1 ✅ | 12.1 | 8.5 | 0.4 | 2.2–3.7 GB |

## What follows

- **English:** Parakeet TDT 0.6B v2 is under the bar. Its files are 661 MB (the 460 MB first noted here was the
  compressed archive), so it can pass but not be the default. The full gate through the app pipeline is below.
- **Japanese:** nothing passes. Parakeet ja (7.6) is better than SenseVoice (8.5): a labeled choice at most.
- **Korean:** nothing passes. Qwen3-ASR 0.6B (8.5) is better than SenseVoice (9.6) but peaks above 3 GB, so it
  would be a Desktop-only choice. Zipformer Korean is past twice the allowed error: dropped.
- Qwen3-ASR 1.7B is not screened: exporting it needs more than this VM's 4 GB.

## English gate run (Parakeet TDT 0.6B v2, app pipeline)

`OnDeviceAsrBenchTest` with `AUTOFLOW_ASR_MODEL=parakeet-tdt-0.6b-v2` on this VM (2 vCPU, 4 GB), the same 25
FLEURS en test clips; Gemini's 2.3 % is from the gate run, so the bar stays 5.3 %.

| Check | Bar | Result |
|---|---|---|
| Accuracy (number-free WER) | ≤ 5.3 % | 4.7 % (raw 5.9 %) PASS |
| Timing ±300 ms | ≥ 90 % | 24 / 25 PASS |
| 2 min silence + 2 min music (Kevin MacLeod, CC BY 4.0) | no text | 0 lines PASS |
| 60 min (six passes of Tears of Steel's 10 min) | no crash or out-of-memory | 6 / 6, peak RSS 1.4 GB PASS |
| Speed | recorded | 10 min in 46 s (real-time factor 0.08) |

Two changes to the pipeline came first, both measured on the same clips:

- **Long reads, short lines.** At an 8 s cut the transducer lost the words at the cut ("hump. Chubb"): 5.3 %. A
  transducer now reads up to 20 s at once, and a line over 8 s is split at its token times (after a sentence end,
  else a comma, else the longest silence): 4.7 %.
- **Lines start at the first token.** The padded VAD edge started lines up to a second early: a line now starts no
  earlier than its first token. Parakeet en went from 20 to 24 / 25; SenseVoice from en 20, ja 23 to 25 / 25 in all
  four languages, its text unchanged.

Verdict: **en pass** — a choice after Gemini with its score (download over 500 MB, so not the default).
