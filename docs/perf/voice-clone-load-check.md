# Voice clone (VoxCPM2) — load check

VoxCPM2 (Apache-2.0, https://huggingface.co/openbmb/VoxCPM2) on **mainline llama.cpp** (`llama-tts`), run as a
separate program like ffmpeg. This page answers whether it builds, clones a Burmese voice and fits a phone,
before any gate.

## How (2026-12-11)

- llama.cpp `e43fe3ba` (2026-12-11), CPU only, static, `cmake --build build --target llama-tts llama-quantize`.
- Files: `ggml-org/VoxCPM2-GGUF` — `VoxCPM2-Q8_0.gguf` (1.57 GB) requantized to **Q4_K_M** (916 MB) with
  `llama-quantize --allow-requantize`; `mmproj-VoxCPM2-BF16.gguf` (2.01 GB) as published.
- Reference voice: the first 5 s of one FLEURS `my_mm` dev clip. Text: «မင်္ဂလာပါ။ ဒီနေ့ ရုပ်ရှင်အကြောင်း ပြောပြပါမယ်။»
- Machine: 2 vCPU, 4 GB RAM Linux VM, 2 threads, `-c 1024`. Intelligibility judged by numbers: the take is
  transcribed back with Nara SAR ([on-device-asr-burmese.md](on-device-asr-burmese.md)).

## Result

| Check | Result |
|---|---|
| Builds (Linux x64) | ✅ `llama-tts` 13.2 MB stripped, static |
| Burmese voice clone | ✅ 3.0 s of 48 kHz audio; transcribed back as the same words (spaces and `။` aside) |
| Speed | 46.8 s for 3.0 s of audio (real-time factor ≈ 15 on 2 vCPU) |
| Peak memory | **3.85 GB** with a 5 s reference |
| 30 s reference, or Q8_0 weights | ❌ killed for memory on this 4 GB machine |
| Default context (no `-c`) | ❌ killed for memory; `-c 1024` is needed |
| Voice design without a reference | ✅ runs; one word was misheard (မ → န) |

## What follows

- **Desktop:** works as an opt-in choice; warn that it is slow.
- **Android:** peak memory is above the 3 GB line, so Desktop only for now. The mmproj is 2 GB in BF16; a
  smaller mmproj (converted from the original weights on a bigger machine) is the one try left for phones.
- The reference clip is cut to 5–10 s before cloning; the program is started with `-c 1024`.
- Android builds (two arm64 CPU builds), the consent screen and the gate (word error of takes read back,
  speaker similarity) are still to do.
