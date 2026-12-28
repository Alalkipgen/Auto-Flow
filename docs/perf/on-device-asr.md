# G-ASR — on-device speech to text (Phase 15 F3c)

Spec (the v1 plan ([PLAN.md](../PLAN.md)) §7): "on the reference clips (zh / en / ko / ja) CER/WER ≤ Gemini
+ 3 pts; cue timing ±300 ms ≥ 90 %; 10 min of audio ≤ 5 min on the phone; a 60-min source with no crash / OOM". This
page fixes how each part is measured **before** the run (R-5); the run's report is added below it unedited. One fix
round is allowed after a fail (R-1); a language that still fails stays on Gemini, and a partial pass ships only the
languages that pass.

## Reference clips

- **FLEURS** (google/fleurs, CC BY 4.0) — read Wikipedia sentences, many speakers and microphones. `en_us`,
  `cmn_hans_cn`, `ja_jp`, `ko_kr`; the **test** split, the first 25 distinct sentences of each (one recording per
  sentence) in the archive's order — 100 clips, ≈ 12 s each, fetched by `tools/asr-bench-clips.py` (the same order
  every run, no picking). yue is not in the v1.0 gate (no Cantonese reference was set then); `th_th`, `hi_in` and
  `yue_hant_hk` join the same way for the Thai, Hindi and Cantonese runs (no checked starts: the loudness onset).
- **Tuning reads dev, not the gate clips.** One local run with F3b's settings on the test clips showed the lost first
  words (below); from then on every setting was chosen on the first 25 sentences of FLEURS **dev**
  (`asr-bench-clips.py <dir> 25 dev`) and frozen in `VadTuning` before the run.

## Accuracy — CER / WER ≤ Gemini + 3 points, per language

- **Scoring** (`AsrScore`, the same for both engines): lower-case, full-width ASCII made plain, every character that
  is not a letter, digit or combining mark (Thai and Devanagari vowel signs) becomes a space; zh / yue / ja / ko / th by
  character with spaces dropped (CER), en / hi by word (WER), my by syllable;
  Levenshtein edits over the reference length, summed over a language's 25 clips (not averaged per clip).
- **Number-free** is the gate's score: FLEURS spells numbers out ("twenty-five", "二十五") while both engines write
  digits, so digits, CJK numerals and English number words are left out on both sides. The raw score is reported too.
- **On-device:** `SherpaSpeech` exactly as the app would call it — each clip's 16 kHz PCM, the source language given
  (the app passes the project's language; `auto` is not judged), the frozen `VadTuning`, the lines joined.
- **Gemini baseline:** the app's `GeminiTranscribeProvider.transcribeScenes`, one request a language: the 25 clips
  joined with 1 s of silence into one AAC (as `SceneAudio` sends), each clip a scene, the language given, the first
  model of `config/models.json` `text.candidates` (the list the app transcribes with — Flash today; the chain's
  later models are not tried, so a Lite answer cannot slip in; a fallback service's Gemini, since removed, only once the
  Gemini key was at its usage limit — the owner's rule of 2026-12-02). A clip's text = the lines of its scene.
- **No baseline** when a language was answered by a Lite model or not at all: that language is not judged in this run
  (not a fail); it is run again on the other key.
- **Pass:** on-device number-free rate × 100 ≤ Gemini number-free rate × 100 + 3.

## Cue timing — ±300 ms ≥ 90 %, per language

- **Reference:** where each test clip's speech starts, fixed before the run in `tools/asr-bench-onsets.json` and
  independent of what either engine outputs. Two candidates were taken for each clip: the **loudness** onset
  (`onset_ms` in `asr-bench-clips.py`: the sound band-passed to 250 Hz – 4 kHz, 10 ms frames; floor = 10th percentile,
  peak = 99th; the first 100 ms whose frames all reach max(floor + 10 dB, floor + ¼ of floor→peak)) and the time of
  the first word in SenseVoice's own alignment of the **whole** clip (no VAD — not the path under test). Where they
  agree within 150 ms (62 clips) the loudness onset is kept; where not (38 — breaths, microphone hiss before the
  first word, clicks; the alignment also ran up to ≈ 200 ms early) the start was read off the clip's spectrogram and
  waveform (`"by": "eye"`).
- **Hit:** an on-device line (non-empty text) starts within ±300 ms of the clip's speech start.
- **Pass:** hits ≥ 90 % of the language's 25 clips. Gemini's lines are measured the same way (scene time − scene
  start) and reported for comparison only.
- *Why not the film's subtitles:* `TOS-en.srt` (Tears of Steel) starts 74 of its 76 cues in the first 600 s on a whole
  or half second — it is hand-timed to 0.5 s and cannot judge ±300 ms. Its hits are reported as information only.

## Speed and long sources

- **Runner speed** (information): the first 600 s of *Tears of Steel* (English, CC BY 3.0 — the film `live-ai.yml`
  already downloads) through one `SherpaSpeech`, wall time on the GitHub runner (2 threads).
- **Phone ≤ 5 min for 10 min of sound:** measured on the owner's phone (arm64-v8a) in the F7 QA session, or earlier
  through the app once the Settings test exists. Until then the report says **PHONE_PENDING** and on-device ASR is
  not offered by default on Android (R-1).
- **60-min source:** the same 600 s six times through one engine (3 600 s of sound, the way the app goes through a
  long source a stretch at a time) — every pass finishes, peak RSS reported. On the phone: PHONE_PENDING, as above.

## What the run decides

1. Per language: **PASS** = accuracy and timing pass. Only passing languages may get the on-device choice (F5 U-1)
   and the Recap / Subtitles default "free first"; the rest stay Gemini.
2. The numbers go in DECISIONS (D-207) with this page's report.
3. Dubbing's 10 → 45 min source limit also needs G-COST (F6) — not decided here.
4. A fail gets one fix round (R-1), judged on a new run of this page's method unchanged.

## Floor, guards and the edge (fixed 2026-12-12, before the Thai / Hindi / Cantonese runs)

- **Floor:** a language that misses the bar but whose number-free error is at most `max(2 × bar, 15 %)` (no upper
  cap) with at least 75 % of its lines within ±300 ms is **⚠ below the bar**: a labeled choice after Gemini, never a
  default, never used by itself (`AsrScore.floor`, `AsrBenchReport.TIMING_FLOOR`). Speech gets the 15 % minimum
  because its errors are visible and the user fixes the draft; OCR and voices keep twice the bar.
- **Script guard** (never relaxed): at least 95 % of the letters the model writes for a language are in that
  language's own script(s) (`AsrScore.script`: th Thai; hi Devanagari; zh / yue Han; ja Han + kana; ko Hangul + Han;
  en Latin; my Myanmar). A model that guessed the wrong language fails it whatever its error.
- **Speed guard** (never relaxed): 10 min of sound in at most 10 min on the runner (`minutesPer10Min` ≤ 10).
  Phone figures still never block.
- **Edge rule:** 25 clips move 2–3 points between runs, so a number-free error within 1.5 points of its bar or its
  floor is run again on 50 clips (`clips = 50` in `.github/live-ai-run.txt`) and judged on all 50.
- The report's table adds the bar / floor, the script share and the verdict (**PASS**, ⚠ below the bar, FAIL), and
  names the languages on the edge.

## Findings before the run (tuning on dev)

- **Lost first words.** Silero at threshold 0.5 missed the soft start of quiet recordings (FLEURS has clips peaking
  near −50 dBFS): "However, due to …" came out as "due to …"; and SenseVoice reading exactly the VAD's stretch lost
  word edges. `SherpaSpeech` now gives the VAD a level-matched copy of the sound (its loud frames brought to
  −20 dBFS, at most +40 dB louder, never quieter), reads each stretch from the **original** sound with 300 ms
  around it (never past halfway to the next stretch), ends a stretch after 500 ms of silence (was 250), and starts
  a line 200 ms before the VAD's start (never before the previous stretch's end) — `VadTuning`, `SpeechCuts`.
- **Dev, number-free, 25 clips each** (F3b settings → frozen settings): en WER 13.1 → 4.8 %, zh CER 4.9 → 4.4 %,
  ja 7.8 → 5.6 %, ko 11.3 → 9.9 %. Tried and not taken: threshold 0.35 (no better), joining stretches up to 12 s
  (en 5.6 %, worse), no padding (en 7.0 %).
- **Dev timing** against the loudness onset alone: 89 / 100 (en 24, zh 25, ja 15, ko 25). Every ja miss looked at
  had microphone hiss before the first word that the loudness onset took for speech while the VAD was right — why
  the test clips' starts were checked by eye (above) instead of trusting loudness.
- **Film (information):** the first 600 s of Tears of Steel in 19 s on one thread of a 2-core machine
  (≈ 0.03 × real time), 52 lines, 22 / 76 subtitle cue starts within ±300 ms (the cues are timed to 0.5 s); six
  passes through one engine with no crash, peak RSS 830 MB (JVM included).
- SenseVoice writes Korean with its own word spacing; CER drops spaces, so spacing is not scored. Shown to a user it
  can read oddly — noted for F5 U-1. `auto` (language not given) is not judged; the app passes the project's
  language.

## Run (live run 47064104099, 2026-12-03, `key = second`)

The report below is unchanged (also in [`on-device-asr/run-47064104099.md`](on-device-asr/run-47064104099.md)).

### What it decided

- **zh passes G-ASR** on the runner: number-free CER 9.3 % (Gemini 36.1 %), 25 / 25 starts within ±300 ms. Checked after
  the run: Gemini wrote all 25 zh answers in **Traditional** characters while FLEURS `cmn_hans_cn` is Simplified, so
  its 36.1 % is mostly the script, not mishearing. Folding both sides to Simplified (OpenCC `t2s`, offline on the run's
  saved `gemini.json` / `on-device.json`, the same raw edit distance as the report's raw columns): Gemini 9.1 %,
  on-device 8.9 % — **zh still passes** (≤ 9.1 + 3). The scorer gets the same fold before any later run (Q-72).
- **en, ja, ko fail** on accuracy — on-device 7.6 / 8.8 / 9.2 % against Gemini 2.3 / 3.2 / 2.9 % (bars 5.3 / 6.2 /
  5.9 %); en also on timing (20 / 25 = 80 % < 90 %; ja 23 / 25 and ko 25 / 25 pass). The test clips read worse than
  dev did (en 4.8 → 7.6 %, ja 5.6 → 8.8 %), so the dev tuning did not carry over. en and ko's Gemini answers came from
  the fallback's `gemini-3.8-flash` (the second key was at its daily Flash limit), zh and ja's from `gemini-3.5-flash`.
- By R-1 each failed language gets **one fix round**, judged by this page's method unchanged on a new run; a language
  that still fails stays on Gemini. A 6-point gap is not a VAD setting — Q-72 asks what the fix round may change.
- **Speed and size:** 10 min of sound in 9.9 s on the runner (2 threads); six 10-min passes through one engine, no
  crash, peak RSS 700 MB. Phone ≤ 5 min and the 60-min check on a phone: **PHONE_PENDING** — until the owner's phone
  QA, on-device ASR is not offered by default on Android (R-1).
- **What ships:** only zh may get the on-device choice and the free-first default (F5 U-1), after the phone checks; the
  engine and models stay because zh passed.

### G-ASR run (sherpa-onnx 2.0.1)

| Language | Clips | Unit | On-device (number-free) | Gemini (number-free) | On-device raw | Gemini raw | Gemini model | Accuracy | Timing ±300 ms (on-device) | Timing (Gemini, info) | G-ASR |
|---|---|---|---|---|---|---|---|---|---|---|---|
| en | 25 | WER | 7.6 % | 2.3 % | 8.5 % | 3.0 % | gemini-3.8-flash | FAIL | 20 / 25 FAIL | 5 / 25 | FAIL |
| zh | 25 | CER | 9.3 % | 36.1 % | 8.9 % | 34.9 % | gemini-3.5-flash | PASS | 25 / 25 PASS | 8 / 25 | **PASS** |
| ja | 25 | CER | 8.8 % | 3.2 % | 8.6 % | 3.1 % | gemini-3.5-flash | FAIL | 23 / 25 PASS | 5 / 25 | FAIL |
| ko | 25 | CER | 9.2 % | 2.9 % | 8.8 % | 2.9 % | gemini-3.8-flash | FAIL | 25 / 25 PASS | 4 / 25 | FAIL |

- Speed: 10 min of sound in 9.9 s on the runner; phone ≤ 5 min: PHONE_PENDING
- 60 min: 6 / 6 passes of 10 min with one engine, no crash, peak RSS 700 MB; on a phone: PHONE_PENDING
- Film (information — its cues are timed to 0.5 s): 22 / 76 Tears of Steel cue starts with an on-device line within ±300 ms
- Gemini: 4 requests, 41724 tokens

Languages that pass G-ASR on the runner: zh. On-device is offered for them once the phone checks pass (R-1).

### Default try per language (500 MB or less, same engine) — 2026-12-11

One candidate per language that could be the default on sherpa-onnx 2.0.1, judged by this page's method; a default
downloads 500 MB or less. Sizes are what the app downloads — the model files, not the compressed archives upstream
(about 480 / 490 / 330 MB).

| Language | Candidate | Download | Result |
|---|---|---|---|
| en | Parakeet TDT 0.6B v2 int8 | 661 MB | Too large for the default; it passed this gate (4.7 % WER) and stays a choice after Gemini |
| ja | Parakeet TDT-CTC 0.6B ja int8 | 656 MB (one file) | Too large; not run, closed |
| ko | Zipformer Korean 2024-06-24 int8 | 76 MB | **FAIL** — CER 12.4 % number-free (12.2 % raw) on the 25 test clips against the bar 5.9 % (Gemini 2.9 %; SenseVoice 9.2 %); timing 25 / 25 |

Korean was run on a 2-core machine (2 threads) with the test split's fixed clips; the Gemini side is the run above.
The model hears nothing in a quiet recording as it is (6 of 10 dev clips at −52 to −56 dB RMS came back empty), so it
was given the level-matched copy the VAD reads (dev: 60 % → 21.5 % CER) before the test clips were read once. Its own
sample clips read at 1.3 % CER: the gap is FLEURS's read news against the conversational speech it learnt from. The
candidate is deleted; Korean stays on Gemini with SenseVoice as the below-the-bar choice, and English, Japanese and
Korean wait for the larger choices (Qwen3-ASR).

### Larger choices per language (Qwen3-ASR, same engine) — 2026-12-12

Qwen3-ASR on sherpa-onnx 2.0.1 ([on-device-asr-qwen3.md](on-device-asr-qwen3.md)), choices after Gemini at any size,
judged by this page's method with Gemini on the same clips in the same run.

| Language | Model | Download | Error (number-free) | Gemini | Timing | Result |
|---|---|---|---|---|---|---|
| en | Qwen3-ASR 0.6B int8 | 988 MB | 5.1 % WER | 3.8 % | 20 / 25 | Not offered — Parakeet beats it on accuracy, size and speed |
| zh | Qwen3-ASR 0.6B int8 | 988 MB | 7.2 % CER | 7.9 % | 25 / 25 | **✅ choice** beside SenseVoice (the default) |
| ja | Qwen3-ASR 0.6B int8 | 988 MB | 12.7 % CER | 3.5 % | 23 / 25 | Not offered — SenseVoice beats it on accuracy, size and speed |
| ko | Qwen3-ASR 0.6B int8 | 988 MB | 5.9 % CER | 2.8 % | 25 / 25 | **⚠ choice** (bar 5.8 %) beside SenseVoice |

Peak RSS 2513 MB over 60 min (Android and Desktop); 10 min of sound in 52 s on the runner.

Qwen3-ASR 1.7B (our int8 export, the same engine; [on-device-asr-qwen3.md](on-device-asr-qwen3.md)):

| Language | Model | Download | Error (number-free) | Gemini | Timing | Result |
|---|---|---|---|---|---|---|
| en | Qwen3-ASR 1.7B int8 | 2.36 GB | 3.2 % WER | 3.8 % | 20 / 25 | **⚠ choice** (timing under 90 %) — the fewest wrong words of the three English models |
| zh | Qwen3-ASR 1.7B int8 | 2.36 GB | 6.9 % CER | 9.8 % | 25 / 25 | **✅ choice** |
| ja | Qwen3-ASR 1.7B int8 | 2.36 GB | 5.8 % CER | 3.3 % | 23 / 25 | **✅ choice** beside SenseVoice (⚠) |
| ko | Qwen3-ASR 1.7B int8 | 2.36 GB | 5.1 % CER | 2.7 % | 25 / 25 | **✅ choice** |

Peak RSS 4750 MB over 60 min, so Desktop only (Platform split by memory); 10 min of sound in about 3 min on the
runner. Whisper Large-v3, its fallback, was not needed.

### Burmese (Nara SAR, same engine) — 2026-12-12

Nara SAR ([on-device-asr-burmese.md](on-device-asr-burmese.md)), judged by syllables on 50 FLEURS test clips with Gemini on
the same clips in the same run.

| Language | Model | Download | Error (syllables) | Gemini | Timing | Result |
|---|---|---|---|---|---|---|
| my | Nara SAR int8 | 366 MB | 6.9 % | 14.6 % | 49 / 50 | **Default** (passed, ≤ 500 MB) |

Peak RSS 1419 MB over 60 min (Android and Desktop); 10 min of sound in 14.1 s on the runner.

### Thai, Hindi and Cantonese (Qwen3-ASR, same engine) — 2026-12-12

Judged by this page's method ([on-device-asr-gaps.md](on-device-asr-gaps.md), with the runs, the language hint and the
models that failed: omniASR for Thai and Hindi, SenseVoice for Cantonese, Nara SAR for English).

| Language | Model | Download | Error (number-free) | Gemini | Timing | Result |
|---|---|---|---|---|---|---|
| yue | Qwen3-ASR 0.6B int8 | 988 MB | 14.0 % CER | 13.1 % | 50 / 50 | **✅ choice** (Android and Desktop) |
| th | Qwen3-ASR 0.6B int8 (Thai hint) | 988 MB | 16.8 % CER | 7.2 % | 43 / 50 | **⚠ choice** (Android and Desktop) |
| th | Qwen3-ASR 1.7B int8 (Thai hint) | 2.36 GB | 10.9 % CER | 7.2 % | 43 / 50 | **⚠ choice** (Desktop) |
| hi | Qwen3-ASR 1.7B int8 (Hindi hint) | 2.36 GB | 15.2 % WER | 7.6 % | 45 / 50 | **⚠ choice** (Desktop) |

Hindi on Qwen3-ASR 0.6B failed (25.4 % WER), so Android has no on-device model for Hindi yet.
