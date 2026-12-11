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
