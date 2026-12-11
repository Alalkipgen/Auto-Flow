# Voice clone (VoxCPM2) — gate

A creator's own voice instead of the Edge voices every recap app uses: VoxCPM2 clones a voice from a short reference
clip, with no transcript. The load check ([voice-clone-load-check.md](voice-clone-load-check.md)) found that mainline
llama.cpp builds it and clones a Burmese voice that reads back as the same words, at 3.85 GB peak with the BF16
mmproj. This page is the gate, its bars fixed before the run.

## The model and the engine

- [VoxCPM2](https://huggingface.co/openbmb/VoxCPM2) (revision `7936080b`), Apache-2.0, about 2B; 48 kHz.
- Mainline llama.cpp `e43fe3ba` (2026-12-11), `llama-tts`, CPU only, static (`tools/llama-tts-build.sh`); one program
  run per line, as the app would run it (`-c 2048`, every core, seed 42).
- The backbone in **Q4_K_M**, quantized from ggml-org's BF16 GGUF (revision `7ea3060b`). The mmproj (LocEnc, LocDiT,
  the residual LM) in **Q8_0**, converted from the original weights with llama.cpp's converter (the AudioVAE stays
  F32), the one try left to bring the peak under 3 GB for phones; if the converter cannot make it, ggml-org's BF16
  mmproj (2.01 GB) runs instead and the run says so. Both files go onto `models-1` with their SHA-256.

## Gate (bars fixed before the run)

Workflow `voice-clone.yml` (push a change to `.github/voice-clone-run.txt`): `tools/voice-clone-takes.py` makes the
takes and the measures, no AI calls; `NaraMiniBenchLiveTest` (the takes' JSON says `gate: clone`) has Edge Thiha and
Nilar speak the same lines, measures every take, reads all of them back through Gemini the app's way (10 clips a
request), and `CloneGate` gives each reference voice its verdict.

| Check | Bar |
|---|---|
| Reference voices | Two speakers of OpenSLR 80 (Burmese, CC BY-SA 4.0, bench only): 7712 and 5903, 20–30 s of each speaker's first lines. The owner's voice joins when a clip is given; FLEURS names no speakers, so it cannot give the same speaker's other clips |
| Text | The 25 lines of the voice gate: the five Voice Bench sentences (1–5), numbers, dates and money (6–19), Latin names (20–25) |
| Says the words right | Mean read-back syllable error on lines 1–5 **≤ the worse Edge voice's + 3 points** in the same run. Lines 6–25 are reported for information: the clone gets the text as written, with no numbers-as-words frontend |
| Sounds like the reference | Voice match: the mean speaker-embedding cosine (WeSpeaker ResNet34, sherpa-onnx, bench only) between the reference and each take; bar = the midpoint between the same speaker's other real lines (up to five) and the Edge Voice Bench takes, each against the same reference |
| AudioCheck | No more warnings over the 25 takes than the Edge voice with more |
| Memory | Peak memory recorded; **≤ 3 GB** keeps it on Android, above it the clone is Desktop only |
| Speed | Real-time factor recorded (4-core runner); phone figure non-blocking |
| Stability | 10 minutes of sound, one program run per line, with no crash or out-of-memory, on each CPU build: x64 (Desktop) and arm64 with and without dot-product instructions (the flags of the two Android builds; run on an arm64 Linux runner) |

Verdict per reference voice: every bar → **pass**; within 6 points on lines 1–5, closer to the reference than Edge,
at most 3 warnings more than Edge and stable → **floor** (a ⚠ choice); else **fail**. The gate's verdict is the worst
of its reference voices: pass → a choice; floor → a ⚠ choice; fail → the Howard fallback, one trial.

## Results

Not run yet.
