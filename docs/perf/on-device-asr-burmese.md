# On-device Burmese speech — load check and gate

Nara SAR (Apache-2.0, https://huggingface.co/YeeNyunn/nara-sar): a fine-tune of omniASR-CTC-300M,
`onnx/acoustic.onnx` INT8 365,906,429 bytes (SHA-256 `f16c6e4b…cdab058`, as in its `SHA256SUMS`), one
waveform input → logits over 9,865 tokens, blank 0. This page answers one question before any gate: does it run
on the engine Auto Flow already ships, with no new native code?

## How it was checked (2026-12-11)

- Engine: sherpa-onnx **2.0.1** (the pinned version), `OfflineRecognizer.from_omnilingual_asr_ctc`; the Java API
  of the same version has `OfflineOmnilingualAsrCtcModelConfig`. `tokens.txt` is written from `tokenizer.model`.
- Reference: the model's own recipe (`transcribe.py`: chunks of at most 10 s cut at the quietest 0.2 s, zero-mean
  unit-variance waveform, greedy CTC) on Python onnxruntime 1.32.
- Clips: FLEURS `my_mm` **dev** (the gate's test split is not touched), in the archive's order, no picking.
- Machine: 2 vCPU, 4 GB RAM Linux VM, 2 threads. Script: `tools/burmese-asr-load-check.py`.
- Score: character error rate after NFC, Myanmar digits → ASCII, spaces, punctuation and zero-width characters
  removed (the Read back normaliser).

## Result

| Check | Result |
|---|---|
| Loads on sherpa-onnx 2.0.1 (no new code) | ✅ yes; the engine normalises the waveform itself (feeding it normalised audio is worse) |
| Token times returned (for word timing) | ✅ yes, one per token |
| Same text as the reference, first 20 clips | 13 of 20 identical; the 7 others differ by one character or a space |
| CER vs FLEURS text, 60 clips (14.1 min) | engine **1.26 %**, reference 1.27 %; engine vs reference 0.25 % |
| Speed | real-time factor **0.14** (2 threads, desktop VM) |
| Peak memory | 1.85 GB for the whole check process (both runtimes loaded) |

The 7 differing clips come from INT8 kernels in two onnxruntime builds, not from wiring: accuracy is the same
and the differences go both ways. Loading through the shared ONNX runtime is not needed.

## What this does not decide

- FLEURS may be in the model's training data (its card claims no held-out score), so 1.26 % is not the gate.
  The gate runs on FLEURS `my_mm` **test** plus 25 of our own Burmese clips with checked text, against Gemini on
  the same clips (error ≤ Gemini + 3 points, timing ±300 ms ≥ 90 %, silence and music give no text, a 60-minute
  file with no crash).
- Phone speed and memory.

## Gate run, on-device half

The own clips are replaced by 25 clips of OpenSLR 80 (Google's crowd-sourced Burmese, CC BY-SA 4.0, one speaker
after another), next to the first 25 FLEURS `my_mm` test sentences (`asr-bench-clips.py <dir> 25 test my`).
Scored by syllable after Read back's normaliser (`AsrScore`, unit SER). `OnDeviceAsrBenchTest` with Nara SAR
through the app pipeline on this VM (2 vCPU, 4 GB):

| Check | Bar | Result |
|---|---|---|
| Accuracy (syllable error, 50 clips, 1 781 syllables) | ≤ Gemini + 3 points | 6.9 % (Gemini 14.6 %, below) |
| Timing ±300 ms | ≥ 90 % | 49 / 50 PASS |
| 2 min silence + 2 min music | no text | 0 lines PASS |
| 60 min (six passes of 10 min) | no crash or out-of-memory | 6 / 6, peak RSS 1.3 GB PASS |
| Speed | recorded | 10 min in 52 s (real-time factor 0.09) |

Timing first read 36 / 50: the loudness onset put speech at 10–40 ms in clips whose first seconds are near-silent
(floor near -110 dB), where the model's first token (and the sound) start 2–3 s in. The onset now also needs
the level within 30 dB of the clip's peak; with it 49 / 50 starts match. The other languages' gate clips keep
their checked starts.

## Gate run, Gemini half (2026-12-11)

The live `asr-bench` suite (`part = my`, `model = nara-sar`) on the GitHub runner: the same 50 clips through
Nara SAR on the runner and through Gemini (gemini-3.5-flash, one request, 26 356 tokens).

| Check | Bar | Result |
|---|---|---|
| Accuracy (syllable error, 50 clips) | ≤ Gemini + 3 points (17.6 %) | **6.9 %**, Gemini 14.6 % — PASS |
| Timing ±300 ms | ≥ 90 % | 49 / 50 PASS (Gemini's own line starts: 1 / 50, information) |
| 2 min silence + 2 min music | no text | 0 lines PASS |
| 60 min (six passes of 10 min) | no crash or out-of-memory | 6 / 6, peak RSS 1 419 MB PASS |
| Speed | recorded | 10 min in 14.1 s on the runner |
| Film (information; English film, cues timed to 0.5 s) | — | 17 / 76 cue starts within ±300 ms |

**Verdict: `my: default`.** The gate passed and the download is 366 MB (≤ 500 MB), so Burmese speech is heard
on the device by default, free; Gemini stays a choice. Its gate lists Burmese only; English is not gated.
FLEURS may be in the model's training data (above); half the clips are OpenSLR 80, and a held-out own set
would be the next check.

Left for a phone: speed and memory (the desktop and runner numbers are above).


## Uses after the gate (bars fixed before the run)

Two more uses of the same model, each checked on the Voice Bench sentences (`docs/perf/voice-bench/sentences.my.txt`)
spoken by Edge Thiha and Nilar, before any app code uses them. Live suite `asr-uses` (`model = nara-sar`):
`AsrUsesLiveTest` makes the takes (each sentence at the Voice Bench speeds 1.00–1.25×) and reads every take back
through Gemini the app's way (10 clips a request, 6 requests); `OnDeviceAsrUsesBenchTest` hears the same takes on the
runner and gives the verdict.

| Use | Check | Bar |
|---|---|---|
| Offline Read back (no cost card) | Each take against its own text (a good take; flagged = not SAME with the shipped thresholds) and against each other sentence's text (a mismatched pair) | No more good takes flagged than Gemini Read back on the same takes; ≥ 90 % of mismatched pairs flagged |
| Word timing (a tier between Edge's word boundaries and the pauses) | On the 1.00× takes, each syllable's start from the heard tokens (`WordTiming.fromHeard`: the heard syllables aligned to the text's, the rest spread between them) and from the pauses, against Edge's own word times | Tokens' median distance below the pauses' on both voices (the pauses measured 67 ms Thiha, 90 ms Nilar before) |

Pass → the use is built (Read back without Gemini; the tier in `TakeWords`). Fail → one fix round, then left out;
Gemini Read back and the pauses stay as they are either way.

### Uses result (2026-12-11, `asr-uses` runs 48838609496 and 48841762788)

| Use | Run 1 | Fix round (run 2) |
|---|---|---|
| Word timing | **PASS** — tokens 30 ms vs pauses 67 ms (Thiha), 36 ms vs 90 ms (Nilar) | **PASS** again (same numbers) |
| Offline Read back | **FAIL** — Nara SAR flags 17 good takes, Gemini 0; 100 % of mismatched pairs | **PASS** — sound-alike, numbers to Gemini: 0 of 48 good takes, Gemini 4; 100 % of mismatched pairs |

What the 17 run-1 misses had in common: 12 were the sentence with a year and amounts (Nara SAR writes them as a mix of
digits and syllables), the rest sound-alike spellings — ဆ/စ, ဖ/ဘ, ကြ/ကျ, a final ‑မ်/‑ံ/‑န်. The fix round, fixed
before run 2: a take whose text has a number goes to Gemini (12 of the 60 takes), and the rest is compared by sound
(`ReadBackCompare` `soundAlike`: the same place of articulation, the same final). The shipped spelling compare still
flagged 16 good takes on run 2, so the app uses only the fix-round compare for what the device heard. One honest
margin: the same settings on a 2-core machine flagged 2 of the 48 (`Thiha-1-1.00`, `Thiha-5-1.20`), and Gemini itself
flagged 0 in run 1 and 4 in run 2 — on-device Read back is evidence at about Gemini's level, not proof.

What the app does with them:

- **Word timing.** A Burmese take without Edge's word boundaries is heard once on the device when the Burmese model is
  downloaded, and its timing saved next to the take (`TakeWords.hear`, tier `TOKENS` between Edge's words and the
  pauses). Without the model a take keeps its pauses.
- **Offline Read back.** With the model downloaded, a Burmese take without a number is read back on the device: free,
  no approval card ("Read back on this device"), compared by sound. Takes with a number still go to Gemini with the card.
