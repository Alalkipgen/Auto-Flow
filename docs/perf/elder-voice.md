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

Not run yet (the run follows this PR).
