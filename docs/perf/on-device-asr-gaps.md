# Speech gaps — Thai, Hindi, Cantonese, and Nara SAR for English

Gate first, then the runs. Bars fixed before the runs: error ≤ Gemini + 3 points on the same clips → ✅; ≤
`max(2 × bar, 15 %)` → ⚠; timing ≥ 90 % of lines within ±300 ms → ✅, ≥ 75 % → ⚠; the hard guards (silence and music,
the script, 60 min with one engine, speed, license) never relax; at most three options per language and platform, and
a model another option beats on accuracy, size and speed is not offered. A default also needs a download of at most
500 MB. A verdict within 1.5 points of its bar or floor is made on 50 clips (the edge rule). Test set: FLEURS test, the
first distinct sentences per language — the clips of the other speech gates ([on-device-asr.md](on-device-asr.md)).

## Gate table

| Language | Model | Download | Error (number-free) | Gemini | Bar / floor | Timing | Script | Result |
|---|---|---|---|---|---|---|---|---|
| th | Qwen3-ASR 0.6B (Thai hint) | 988 MB | 16.8 % CER (50 clips) | 7.2 % | 10.2 / 20.4 % | 43 / 50 | 98 % | **⚠ choice** (Android and Desktop) |
| th | Qwen3-ASR 1.7B (Thai hint) | 2.36 GB | 10.9 % CER (50 clips) | 7.2 % | 10.2 / 20.4 % | 43 / 50 | 100 % | **⚠ choice** (Desktop) |
| th | omniASR CTC 300M | 365 MB | 28.3 % CER (25 clips) | 7.9 % | 10.9 / 21.8 % | 25 / 25 | 90 % | Fail (accuracy and script) |
| th | Whisper Small (int8, Thai) | 375 MB | 27.6 % CER (25 clips) | 7.9 % | 10.9 / 21.8 % | 19 / 25 | 99 % | Fail (accuracy) |
| hi | Qwen3-ASR 0.6B | 988 MB | 25.4 % WER (50 clips) | 7.6 % | 10.6 / 21.2 % | 45 / 50 | 96 % | Fail (accuracy) |
| hi | Qwen3-ASR 1.7B (Hindi hint) | 2.36 GB | 15.2 % WER (50 clips) | 7.6 % | 10.6 / 21.2 % | 45 / 50 | 100 % | **⚠ choice** (Desktop) |
| hi | omniASR CTC 300M | 365 MB | 54.8 % WER (25 clips) | 9.1 % | 12.1 / 24.2 % | 25 / 25 | 66 % | Fail (accuracy and script) |
| hi | Whisper Small (int8, Hindi) | 375 MB | 91.9 % WER (25 clips) | 9.1 % | 12.1 / 24.2 % | 22 / 25 | 100 % | Fail (accuracy: loops) |
| yue | Qwen3-ASR 0.6B | 988 MB | 14.0 % CER (50 clips) | 13.1 % | 16.1 / 32.2 % | 50 / 50 | 99 % | **✅ choice** (Android and Desktop; not a default, over 500 MB) |
| yue | Qwen3-ASR 1.7B | 2.36 GB | 17.9 % CER (25 clips) | — | — | 25 / 25 | 99 % | Not offered — the 0.6B beats it on accuracy, size and speed |
| yue | SenseVoice Small | 240 MB | 35.2 % CER (50 clips) | 13.1 % | 16.1 / 32.2 % | 48 / 50 | 99 % | Fail (accuracy) |
| en | Nara SAR | 366 MB | 25.4 % WER (25 clips) | 3.8 % | 6.8 / 15 % | 25 / 25 | 100 % | Fail (accuracy) — Parakeet stays English's default |

What the user gets:

- **Cantonese** (`yue`) joins the transcript language list. Its model is Qwen3-ASR 0.6B, a ✅ choice the user downloads
  on the language's card; Gemini stays the default.
- **Thai**: Qwen3-ASR 0.6B (⚠) on Android and Desktop, and Qwen3-ASR 1.7B (⚠, fewer wrong characters) on Desktop.
- **Hindi**: Qwen3-ASR 1.7B (⚠) on Desktop only. Android has no on-device model for Hindi: Whisper Small, the one
  more model tried for it, failed too, so Gemini stays Hindi's only speech on Android.
- Guards for every model above: 2 min of silence + 2 min of music gave no text; 6 / 6 passes of 10 min with one engine,
  no crash. Peak RSS: Qwen3-ASR 0.6B 2479–2559 MB (the gate keeps 2513 MB, its 60-min run), Qwen3-ASR 1.7B up to
  4847 MB (Desktop only), omniASR 1321 MB, SenseVoice 693 MB, Nara SAR 1378 MB. 10 min of sound on the runner: 0.6B
  55–60 s, 1.7B 72–97 s, omniASR 32 s, SenseVoice 5 s, Nara SAR 22 s.

## The language hint

Qwen3-ASR can be told the language before it hears the clip. The hint was run against no hint on the same clips
(Qwen3-ASR 0.6B, a per-clip comparison with a rough normalization, for this choice only — not the gate numbers):

| Language | Clips | With the hint | Without | Hint better / worse on |
|---|---|---|---|---|
| th | 50 | 16.8 % | 18.4 % | 20 / 20 clips |
| hi | 25 | 24.9 % | 26.1 % | 12 / 6 clips |
| yue | 25 | 15.1 % | 13.9 % | 5 / 6 clips |
| ko | 25 | 6.3 % | 6.1 % | 8 / 4 clips |

The hint helps Thai and Hindi and does not help Cantonese or Korean; on the 1.7B it did not help Japanese or Korean
either. So the app hints **Thai and Hindi only**; every other language is heard without one, as before.

## Runs

| Run | Model | Languages | Notes |
|---|---|---|---|
| 48995885081 | Qwen3-ASR 0.6B, hint for every language | th, hi, yue, zh, ko (25 clips) | Cantonese and Korean on the edge |
| 48996152774 | Qwen3-ASR 1.7B, hint for every language | th, hi, yue, zh, ja, ko, en (25 clips) | Gemini answered hi, zh, ko, en only |
| 49000799033 | Qwen3-ASR 0.6B, no hint | th, hi, yue, ko (50 clips) | Cantonese ✅; Gemini answered hi and yue |
| 49005121415 | SenseVoice Small | yue (50 clips) | Gemini did not answer; the yue baseline is the run above |
| 49005129110 | Qwen3-ASR 0.6B, Thai hint | th (50 clips) | Gemini returned 4 empty answers |
| 49005901192 | omniASR CTC 300M | th, hi (25 clips) | Closed: fails both |
| 49008678958 | Qwen3-ASR 1.7B, Thai and Hindi hint | th, hi (50 clips) | Gemini did not answer; baselines from the runs above |
| 49008682117 | Nara SAR | en (25 clips) | Gemini did not answer; the en baseline (3.8 %) is the Qwen3-ASR gate's |
| 49012671734 | Whisper Small | th, hi (25 clips) | Not scored: each line was cut short (see below) |
| 49015684117 | Whisper Small, each cut padded to 29 s | th, hi (25 clips) | Closed: fails both; Gemini over its quota, baselines from run 49005901192 |

Gemini baselines. When Gemini did not answer in a run (HTTP 404 from the provider), the baseline is Gemini's answer on
the same clips in another run of the same set. In run 49005129110 Gemini returned 4 empty answers among 50 Thai clips;
an empty answer counts as 100 % wrong in the run's own table (16.1 %), so the Thai bar uses the 46 clips it answered:
Gemini 7.2 % there (bar 10.2 %, floor 20.4 %). On those 46 clips Qwen3-ASR 0.6B reads 17.3 % and the 1.7B 11.1 % — the
same verdicts as on all 50.

Edge rule: Cantonese (0.6B, 13.9 % against a bar of 13.2 % on 25 clips) and Korean were run on 50; Cantonese then
passed (14.0 % against 16.1 %). Korean on 50 clips read 8.7 % with no Gemini answer, so it keeps its earlier ⚠.

omniASR (Meta's omnilingual CTC 300M, sherpa-onnx int8): writes Thai and Hindi partly in other scripts (90 % and 66 %
of characters in the language's script, under the guard) and misses most words; the branch is closed.

Whisper Small (OpenAI, MIT; sherpa-onnx's int8 encoder and decoder, told the language) was the one more model the
plan allowed for Thai and Hindi, since Hindi had no Android model. Its first run read only the start of most lines:
the engine stops a Whisper answer at 6 tokens per second of sound, and Thai and Hindi need more tokens than that for a
short cut, so the run was not scored. Padded with silence to 29 s per cut (the model's 30 s window), the second run
reads Thai at 27.6 % CER (floor 21.8 %) and Hindi at 91.9 % WER (floor 24.2 %): on 7 of the 25 Hindi clips it loops
on one word ("आप आप आप …") for most of its answer, and elsewhere misses many words. The guards held (no text from
silence or music, 6 / 6 passes of 10 min, peak 1641 MB, 10 min of sound in 153–155 s), but both languages fail on
accuracy, so Whisper Small is closed and not shipped.
