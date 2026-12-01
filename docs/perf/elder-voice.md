# Elder voice style — spike (N-18a)

Phase 14, next-level §10 N-18: an older-sounding voice made from any take, judged by read-back CER and the Voice
Bench quality checks, **not by ear** (D-136). Decision: D-188.

## What it is

`media/audio/VoiceStyle` — one ffmpeg audio chain per preset, ffmpeg's own filters only (no library, the same on
Android, Windows and Linux; CI checks every filter on Linux (`VoiceStyleTest` in `check`), Windows (its own step) and
in the Android build (`libffmpeg.so`)):

`aresample=48000,asetrate=<48000 × pitch>,aresample=48000,atempo=<tempo ÷ pitch>,highpass=f=90,equalizer=f=200:t=q:w=1:g=<warmth>,lowpass=f=<Hz>[,vibrato=f=5:d=0.06]`

`asetrate` lowers the pitch and lengthens the sound by the same ratio; `atempo` then sets the length to 1 ÷ tempo.

| Preset | pitch | tempo | highs from | warmth | tremor |
|---|---|---|---|---|---|
| `elder-light` | ×0.94 (≈ −1 semitone) | 0.92 | 7 kHz | +2 dB at 200 Hz | — |
| `elder-strong` | ×0.89 (≈ −2 semitones) | 0.85 | 5 kHz | +3 dB at 200 Hz | 5 Hz, depth 0.06 |

The pitch is measured, not guessed: `core/audio/Pitch` (median F0 of voiced 40 ms frames by normalised
autocorrelation, 60–400 Hz). On a voice-like tone (180 Hz with harmonics, 24 kHz like a Gemini take) real ffmpeg gives
the preset's ratio within 0.02 and the length ÷ tempo within 2 % (`VoiceStyleTest`).

## The bench (one live run, `live-ai.yml` suite `elder-voice`)

`ElderVoiceLiveTest`: Kore (Gemini, today's default Burmese voice) and the Edge Burmese voices (Thiha, Nilar) say the
five Voice Bench sentences (`voice-bench/sentences.my.txt`) once; both presets are made locally from each take (no
extra TTS). Every take gets AudioCheck (each voice against the median loudness of its own plain takes, as the Voice
Bench), its median pitch and a read-back CER — one read-back request per voice and style, so no request hears the same
sentence twice. About 5 Gemini TTS requests and 9 read-back requests; tokens counted against the 250 000 cap (spec
limit 300 000).

## Criteria (set before the run; `ElderVoice` in `ai` test code, unit-tested)

A preset **passes on a voice** when all of these hold:

1. every sentence read back plain is read back in the style too;
2. its mean CER ≤ the plain mean CER + 0.02 (the Voice Bench margin, §6.6);
3. no take gets an AudioCheck finding its plain take did not have (pace, pauses, lead / tail, loudness, peak, clipping);
4. the change is the one asked for: median pitch ratio within ±0.03 of the preset's pitch, median length ratio within
   ±5 % of 1 ÷ its tempo.

**Decision:** N-18b offers the strongest preset that passes on every voice measured (at least two voices). If only
`elder-light` passes, N-18b offers only that; if none passes, there is no N-18b and N-18 stays a spike (an Open
Question for the owner). The numbers of the run go below, unchanged criteria.

## Run

Run [46690657352](https://github.com/Alalkipgen/Auto-Flow/actions/runs/46690657352) (`live-ai.yml`, suite
`elder-voice`, primary key), 2026-12-01: 15 plain takes and 30 styled takes, every one read back; **14 868** Gemini
tokens of the 250 000 cap. The bench's own report, the per-take CSV and the waveforms are in
[`elder-voice/`](elder-voice/elder-voice.md) (the wav takes stay in the run's artifact, not in the repository).

| Voice | Style | CER | plain CER | pitch | length | new findings | verdict |
|---|---|---|---|---|---|---|---|
| Kore | elder-light | 0.089 | 0.063 | ×0.943 | ×1.084 | 4 | fail: CER 0.089 > 0.063 + 0.02; 4 takes with a new finding |
| Kore | elder-strong | 0.096 | 0.063 | ×0.887 | ×1.174 | 5 | fail: CER 0.096 > 0.063 + 0.02; 5 takes with a new finding |
| Thiha | elder-light | 0.010 | 0.016 | ×0.942 | ×1.082 | 0 | pass |
| Thiha | elder-strong | 0.023 | 0.016 | ×0.891 | ×1.171 | 0 | pass |
| Nilar | elder-light | 0.057 | 0.060 | ×0.941 | ×1.083 | 0 | pass |
| Nilar | elder-strong | 0.075 | 0.060 | ×0.892 | ×1.172 | 1 | fail: 1 take with a new finding |

By criterion (unchanged):

1. Read back: every take, plain and styled, was read back (15 / 15, 30 / 30) — pass everywhere.
2. CER ≤ plain + 0.02: Thiha and Nilar pass both presets (Nilar strong 0.075 ≤ 0.080); Kore fails both (light 0.089,
   strong 0.096 > 0.083).
3. No new AudioCheck finding: Thiha passes both; Nilar light passes, Nilar strong has one take louder than its plain
   take (sentence 3, `LOUDER`); Kore light has 4 takes with a new `PEAK` (sentence 5 also `CLIPPING`), Kore strong 5
   with `PEAK` (2 also `CLIPPING`).
4. The change asked for: every voice moved as asked — pitch ×0.941–0.943 (light, asked 0.94) and ×0.887–0.892
   (strong, 0.89); length ×1.082–1.084 (1 ÷ 0.92 = 1.087) and ×1.171–1.174 (1 ÷ 0.85 = 1.176).

**Verdict:** `elder-light` passes on Thiha and Nilar but not on Kore; `elder-strong` passes only on Thiha. No preset
passes on every voice, so by the rule fixed before the run there is **no N-18b**: N-18 stays a spike and nothing
reaches the app (Q-66).

What the numbers point to (an observation, not a new rule): Kore's new findings are peaks. Its plain takes already sit
near the peak limit (sentence 5 has `PEAK` plain), and the warmth boost (+2 / +3 dB at 200 Hz) pushes them over; the
Edge voices are quieter and got none. A gain trim before the warmth (or ffmpeg's `alimiter` at the end) is the obvious
change — but it needs a second live run, which only the owner can allow (one run per spike).
