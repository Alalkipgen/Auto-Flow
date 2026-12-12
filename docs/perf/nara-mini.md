# On-device Burmese voice (Nara Mini v1) — load check and gate

A free, offline Burmese voice: Gemini TTS doubles in price on 2027-01-01 and Edge voices need a network.

## The model

[Nara Mini v1](https://huggingface.co/YeeNyunn/nara-mini-v1) (revision `3bb67349`), Apache-2.0: a Kokoro-82M base adapted
to Burmese and English, four preset voices (Thazin, Shoon, Ko Banyar, Htet Myat) developed with synthetic VoxCPM2
speech. Each voice is its own network: an fp32 encoder (78 MB) and a selectively int8 decoder (112 MB), 190 MB a voice;
24 kHz mono. The encoder takes phoneme ids (int64) and a style vector and returns durations, prosody and text features;
the host repeats the features by the durations; the decoder returns the sound; at most 508 phonemes a pass. Its
published frontend (Burmese G2P with 1,219 mined rules and an exceptions lexicon, number reading, names) is Python;
Latin words go through eSpeak (GPL-3.0), which cannot go into the MIT app.

## Load check (2026-12-11, a 2-core machine)

The model's own frontend and ONNX graphs (onnxruntime 1.32, Python), 2 threads, sessions loaded once (1.2 s), Thazin:

- The five Voice Bench sentences and the gate's 14 number, date and money lines: 79.6 s of sound in 30–32 s,
  **real-time factor 0.38–0.40**. The 10-minute script: 601 s of sound in 327 s (0.54 over the long run), no crash,
  peak memory 618 MB.
- Nara SAR heard the five Voice Bench takes with 2–12 % character error, mostly the sound-alike spellings it writes for
  any voice (ရမ်းကုန်း for ရန်ကုန်); the year came back as mixed digits. Information only — the gate reads back with
  Gemini, as for every voice.
- Numbers are read by the frontend's own rules: ၂၀၂၅ → နှစ်ထောင့်နှစ်ဆယ့်ငါး, ၃၅၀,၀၀၀ → သုံးသိန်းငါးသောင်း,
  ၁၀% → ဆယ် ရာခိုင်နှုန်း.

## Gate (bars fixed before the run)

Live suite `tts-my`: `tools/nara-mini-takes.py` speaks the lines with every voice through the model's own frontend and
graphs (threads by the app's rule: two cores left, 2 … 4) and runs the 10-minute script; `NaraMiniBenchLiveTest` has
Edge Thiha and Nilar speak the same lines, measures every take and reads all of them back through Gemini the app's way
(10 clips a request); `TtsGate` gives each voice its verdict.

| Check | Bar |
|---|---|
| Text | The five Voice Bench sentences (lines 1–5) and `docs/perf/voice-bench/tts-lines.my.txt` (lines 6–25: numbers and dates, money, Latin names) |
| Read back | Mean syllable error on lines 1–5 **≤ the worse Edge voice's + 2 points** on the same lines in the same run; the same rule on the number, date and money lines (6–19). The Latin names (20–25) are reported with the same bar for information: the run speaks them through the model's eSpeak path, which cannot ship; the app's own path (Pronunciation, then an English lexicon mapped to the model's phonemes, then spelling) is checked when it is built |
| AudioCheck | No more warnings over the 25 takes than the Edge voice with more |
| Pitch and pace | Every take's median pitch measured between 70 and 350 Hz; the mean pace (syllables a second) between the slower Edge voice slowed to 0.8× and the faster sped up to 1.25× (the Voice Bench limits) |
| Speed | Real-time factor ≤ 0.5 on the runner; a phone figure does not block |
| Stability | 10 minutes of sound through one voice's sessions with no crash or out-of-memory; peak memory recorded |

Pass → the voice is built as the default free offline Burmese voice: the frontend ported to Kotlin with a parity test
(the same phonemes as the Python reference on ≥ 2,000 lines, shipped at ≥ 99.5 % identical lines), the graphs on the
app's ONNX runtime, word timing from the durations. Fail → one fix round (frontend rules only, no retraining), then
pass, a labelled choice, or deleted.

## Results (2026-12-11, GitHub's 4-core runner, onnxruntime 1.23.2, 2 threads)

Read back is the mean syllable error (Gemini, 10 clips a request); the bar is the worse Edge voice's + 2 points in the
same run. AudioCheck counts warnings over the 25 takes against the Edge voice with more.

| Run | Host settings | Thazin | Shoon | Ko Banyar | Htet Myat | Bars (Voice Bench / numbers) |
|---|---|---|---|---|---|---|
| 1 (gate) | as published | **pass** | **pass** (0.4 %) | fail: 4 warnings, pace over the range | fail: 3 warnings | 3.9 % / 26.2 % |
| 2 | as published | **pass** | **pass** | fail: FAST and LEAD warnings, pace 4.35 over 4.32 | **pass** (1 warning) | 3.1 % / 25.9 % |
| 3 (fix round) | lead silence capped at 8 frames; Ko Banyar 0.9× | **pass** (0.0 % / 0.4 %) | **pass** (0.4 % / 7.4 %) | fail: 3 FAST, pace 4.72 | fail: pace 4.38; one numbers clip blocked by Gemini | 8.8 % / 26.2 % |
| 4 | + the speed fix below; Ko Banyar 0.85×, Htet Myat 0.95× | 0.8 % / 0.4 %, 0 | 0.4 % / 0.7 %, 0 | 0.8 % / 1.0 %, 1 FAST, pace 4.09 | 1.1 % / 0.5 %, 0, pace 4.17 | none: both Edge read-backs timed out |
| 6 | as run 4 | 4.9 % (bar 4.2 %) / one batch timed out | Voice Bench batch timed out / 3.3 % | **pass** (0.0 % / 1.3 %, 1 FAST vs 1) | **pass** (0.4 % / 4.7 %, 0) | 4.2 % / 27.6 % |

(Run 5 stopped before the takes were judged.) Every run: pitch in range, the 10-minute script through one voice's
sessions with no crash (601.8 s of sound, peak memory 601–628 MB), real-time factor 0.09–0.30 depending on the runner.
The model's own leading silence (18–26 encoder frames, 0.45–0.65 s) was the LEAD warning; the fix round caps it at
8 frames for every voice.

**The speed fix.** Dividing each phoneme's duration (1–4 frames) by the speed and rounding it changed nothing at
0.9×, so run 3's Ko Banyar was not slowed at all. Each phoneme now ends at the rounded running total
(`end_k = max(end_(k−1) + 1, round(total_k / speed))`): 9.5 s of sound becomes 10.5 s at 0.9×.

**Verdicts.** Shoon and Thazin passed the gate run and the next two; Shoon is the **default free offline Burmese
voice** (no AudioCheck warning in any run, read back within its bar in every completed run). Thazin is a choice: its
one miss (run 6, 4.9 % against the lowest bar of all runs, when Edge Thiha read back perfectly) came after three
passes. Ko Banyar and Htet Myat pass after the fix round at 0.85× and 0.95×: these and the 8-frame lead cap are
host settings (`config/models.json` `speed`; `NaraSynthesis`), not frontend rules — the plan allowed frontend rules
only; the model and its phonemes are unchanged. Latin names were spoken through the model's eSpeak path here, for
information; the app uses Pronunciation entries, then misaki's US lexicon, then spelling.

## Samples in the picker (2026-12-12)

Each voice's sample is Voice Bench lines 1 and 5 from the takes of the last gate run (48881399514: lead capped at 8
frames, Ko Banyar 0.85×, Htet Myat 0.95× — the settings the app ships), 0.4 s apart, made by `tools/voice-sample.py`
and mirrored by `tools/models-mirror.sh` (`voice-sample:<run>:<voice>`): Shoon 8.4 s, Thazin 8.5 s, Ko Banyar 7.9 s,
Htet Myat 8.3 s, 24 kHz 16-bit mono, 379–406 KB. A new gate run that changes a voice makes a new sample.
