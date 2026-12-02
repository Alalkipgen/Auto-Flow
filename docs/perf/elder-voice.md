# Elder voice style — spike (N-18a)

Phase 14, next-level §10 N-18: an older-sounding voice made from any take, judged by read-back CER and the Voice
Bench quality checks, **not by ear** (D-136). Decision: D-188.

## What it is

`media/audio/VoiceStyle` — one ffmpeg audio chain per preset, ffmpeg's own filters only (no library, the same on
Android, Windows and Linux; CI checks every filter on Linux (`VoiceStyleTest` in `check`), Windows (its own step) and
in the Android build (`libffmpeg.so`)):

`aresample=48000,asetrate=<48000 × pitch>,aresample=48000,atempo=<tempo ÷ pitch>,highpass=f=90,volume=-<warmth ÷ 2>dB,equalizer=f=200:t=q:w=1:g=<warmth>,lowpass=f=<Hz>[,adelay=10:all=1,vibrato=f=5:d=0.06,atrim=start_sample=480,asetpts=PTS-STARTPTS],alimiter=limit=0.7943:level=0:latency=1`

`asetrate` lowers the pitch and lengthens the sound by the same ratio; `atempo` then sets the length to 1 ÷ tempo.
Since Run 2 (Q-66 (b), D-193) half the warmth is taken off the whole take before the boost and a look-ahead limiter
holds the peaks at −2 dBFS (`level=0`: no gain back up; `latency=1`: its delay taken back). Run 1 used the D-188 chain
without `volume` and `alimiter`. The tremor gets 10 ms of silence before `vibrato`, cut off after it (§ The tremor's
lead); Run 2 ran before that was added.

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

## Run 2 (Q-66 (b)) — the chain fixed, the same criteria

The owner chose Q-66 (b) (D-192): one more live run with the chain fixed, judged by the criteria above, **unchanged**.
The fix (D-193) answers what Run 1 showed — the new findings were peaks on Kore, whose plain takes sit near full scale:

- `volume=-<warmth ÷ 2>dB` before the warmth: the boost adds about half its gain to a voice's loudness, so the styled
  take keeps the plain take's loudness (Run 1's one `LOUDER` take was the strong preset on Nilar, +2.0 LU);
- `alimiter` last, ceiling −2 dBFS (1 dB under AudioCheck's −1 dBTP true-peak limit): the resampling, `atempo` and the
  warmth raise the peaks, not the warmth alone: with the warmth left out, the D-188 chain still raised the true peak of
  Kore's Run 1 takes 1, 2, 3 and 5 by 0.5–0.9 dB (take 5 from −0.8 to 0.0 dBTP, one clipped run; take 4 fell by
  0.5 dB). Quieter takes never reach the ceiling, so the limiter leaves the Edge voices as they are.

Nothing else changes: the presets (pitch, tempo, highs, warmth, tremor), the bench (`ElderVoiceLiveTest`, the same five
sentences, new TTS takes, one read-back request per voice and style), the criteria and the decision rule.

**A check offline, not a result.** Run 1's own plain takes (its artifact) through both chains with the local ffmpeg
7.0.2 — loudness change against the plain take, true peak (loudnorm), runs of clipped samples; no request:

| Take | plain LUFS / dBTP | light, D-188 | light, fixed | strong, D-188 | strong, fixed |
|---|---|---|---|---|---|
| Kore 1 | −16.0 / −1.8 | +0.3 LU, −1.0, 0 | −0.7 LU, −2.0, 0 | +0.6 LU, −0.8, 0 | −0.9 LU, −2.3, 0 |
| Kore 2 | −15.5 / −1.1 | +0.5 LU, 0.0, 0 | −0.6 LU, −2.0, 0 | +1.2 LU, 0.0, 3 | −0.4 LU, −2.0, 0 |
| Kore 3 | −16.1 / −1.6 | +0.8 LU, −0.8, 0 | −0.2 LU, −2.0, 0 | +1.3 LU, −0.6, 0 | −0.2 LU, −2.1, 0 |
| Kore 4 | −15.5 / −1.9 | +0.9 LU, −1.0, 0 | −0.1 LU, −2.0, 0 | +1.4 LU, −0.3, 0 | −0.1 LU, −2.0, 0 |
| Kore 5 | −14.3 / −0.8 | +0.6 LU, 0.0, 1 | −0.4 LU, −2.0, 0 | +1.2 LU, 0.0, 2 | −0.4 LU, −2.0, 0 |
| Thiha 1–5 | −25.3…−23.3 / −9.2…−6.3 | +0.5…+1.1 LU | −0.5…+0.1 LU | +1.1…+1.7 LU | −0.4…+0.2 LU |
| Nilar 1–5 | −23.0…−20.0 / −9.6…−4.6 | +1.0…+1.4 LU | −0.0…+0.4 LU | +1.4…+2.0 LU | −0.1…+0.5 LU |

With the fix no take is above −2.0 dBTP or clips, and every take is within 1 LU of its plain take; the Edge voices'
peaks stay 2.5–7.9 dB under the ceiling (−9.9 to −4.5 dBTP), so the limiter leaves them alone and only the trim
changes them. What this cannot show: the read-back CER. Kore
failed criterion 2 mostly on sentence 1 (plain 0.111 → light 0.333), a take with no clipping and the peak at −1.0 dBTP,
so the CER may fail again; only the live run decides, with new takes.

### The tremor's lead (after Run 2; Windows CI, D-193)

On `windows-latest` (ffmpeg 7.0.2, gyan.dev build) `VoiceStyleTest` failed: `elder-strong` gave the near-full-scale
tone a −0.19 dBTP peak (`PEAK`), where the local Linux ffmpeg 7.0.2 gives −2.0. The cause is ffmpeg's `vibrato`
(7.0.2; ffmpeg's master allocates it the same way): its 5 ms delay line is allocated but not zeroed, and read before
it is written, so its first samples are whatever was in that memory. Measured on `windows-latest` (runs 46759990111
and 46760753488; branch `work/phase-14-elder-fix-diag`, never merged):

- run 46759990111, one run per stage: each stage's output up to and including `vibrato` had the same md5 as on local
  Linux; the whole chain, run twice, gave two different outputs (+0.2 dBTP, then −2.0 dBTP with Linux's md5);
- run 46760753488, 10 runs each — `vibrato` alone on 0.5 s of silence: 32 non-zero samples, the loudest at full
  scale, in 10 of 10 runs; with 10 ms of silence before it and those 480 samples cut off after it: none, in 10 of 10;
- the strong chain on the test tone: true peak above −1 dBTP in 6 of 10 runs (runs 2, 6, 7, 8, 9, 10: −0.2 to
  +0.1 dBTP) without the lead, in 0 of 10 with it (all −2.0 dBTP, −12.3 LUFS, the same length).

So the chain puts `adelay=10:all=1` before `vibrato` and `atrim=start_sample=480,asetpts=PTS-STARTPTS` after it.
Run 2 (run 46755570043, on Linux) ran before this. Its 15 `elder-strong` takes are sample for sample what the local
ffmpeg 7.0.2 (Linux) gives from its plain takes with the chain it ran; with the lead added, the same 15 takes keep their
LUFS (0.00 LU change) and length (the same number of samples), and their true peak moves by 0.02 dB or less.

**Then:** the results go below (a "Run 2 result" section). If a preset passes on every voice, the owner is asked before
N-18b (`labs.elderVoice`) is built; if none does, N-18 stays a spike.
