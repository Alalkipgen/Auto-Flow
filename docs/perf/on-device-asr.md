# G-ASR — on-device speech to text (Phase 15 F3c)

Spec ([v1-final-plan](../specs/v1-final-plan.md) §7): "on the reference clips (zh / en / ko / ja) CER/WER ≤ Gemini
+ 3 pts; cue timing ±300 ms ≥ 90 %; 10 min of audio ≤ 5 min on the phone; a 60-min source with no crash / OOM". This
page fixes how each part is measured **before** the run (R-5); the run's report is added below it unedited. One fix
round is allowed after a fail (R-1); a language that still fails stays on Gemini, and a partial pass ships only the
languages that pass.

## Reference clips

- **FLEURS** (google/fleurs, CC BY 4.0) — read Wikipedia sentences, many speakers and microphones. `en_us`,
  `cmn_hans_cn`, `ja_jp`, `ko_kr`; the **test** split, the first 25 distinct sentences of each (one recording per
  sentence) in the archive's order — 100 clips, ≈ 12 s each, fetched by `tools/asr-bench-clips.py` (the same order
  every run, no picking). yue is not in the gate: no Cantonese reference was set, so yue stays on Gemini in v1.0.
- **Tuning reads dev, not the gate clips.** One local run with F3b's settings on the test clips showed the lost first
  words (below); from then on every setting was chosen on the first 25 sentences of FLEURS **dev**
  (`asr-bench-clips.py <dir> 25 dev`) and frozen in `VadTuning` before the run.

## Accuracy — CER / WER ≤ Gemini + 3 points, per language

- **Scoring** (`AsrScore`, the same for both engines): lower-case, full-width ASCII made plain, every character that
  is not a letter or digit becomes a space; zh / ja / ko by character with spaces dropped (CER), en by word (WER);
  Levenshtein edits over the reference length, summed over a language's 25 clips (not averaged per clip).
- **Number-free** is the gate's score: FLEURS spells numbers out ("twenty-five", "二十五") while both engines write
  digits, so digits, CJK numerals and English number words are left out on both sides. The raw score is reported too.
- **On-device:** `SherpaSpeech` exactly as the app would call it — each clip's 16 kHz PCM, the source language given
  (the app passes the project's language; `auto` is not judged), the frozen `VadTuning`, the lines joined.
- **Gemini baseline:** the app's `GeminiTranscribeProvider.transcribeScenes`, one request a language: the 25 clips
  joined with 1 s of silence into one AAC (as `SceneAudio` sends), each clip a scene, the language given, the first
  model of `config/models.json` `text.candidates` (the list the app transcribes with — Flash today; the chain's
  later models are not tried, so a Lite answer cannot slip in; Chatbox AI's Gemini only once the Gemini key is at its
  usage limit — the owner's rule of 2026-12-02). A clip's text = the lines of its scene.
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
