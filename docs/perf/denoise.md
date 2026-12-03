# Speech denoise — N-11a spike (2026-12-01)

**Question** (spec §10, N-11): can RNNoise clean noisy speech through ffmpeg's own `arnndn` filter on all three
platforms, with a model we may ship, and is it better than today's **Reduce noise** (`AudioFilters.voicePolish`:
high-pass, `afftdn`, compressor)?

**Answer: yes for voice recordings — not for a film's own soundtrack.** On a synthetic noisy voice `arnndn` with
RNNoise's original model lowers the noise between phrases by **22 dB** (−34 → −56 dBFS) and keeps the voice's level
(±0.1 dB); today's Reduce noise lowers it by 6 dB and the voice by 1.1 dB. AudioCheck (silence below −40 dBFS) hears no
pause in the noisy clip and 3.5 s of pauses after `arnndn`, as in the clean voice (3.65 s). But on a film excerpt (Tears
of Steel, speech over music and effects) it also removes most of the music: −11 dB outside the dialogue, −2 dB inside
it. So it belongs on recorded voice (Clean up sound on a voice recording, narration and dub takes), never on the movie's
sound. No listening was done (D-136): every number below is measured.

Evidence: `DenoiseTest` (media desktopTest, real ffmpeg; Linux in `check`, Windows in its own CI step) and the CI step
that finds `arnndn` in the Android ffmpeg build. Commands and numbers below are from ffmpeg 7.0.2 (static, Linux).

## The filter in the three builds

| Build | How it is checked | `arnndn` |
|---|---|---|
| Linux — CI's pinned ffmpeg 7.0.2 static (D-28); users' distro builds since FFmpeg 4.3 have it | `DenoiseTest` reads `ffmpeg -filters` (`FfmpegCapabilities.hasArnndn`) and runs it | yes |
| Windows — CI's pinned Chocolatey ffmpeg 7.0.2 | the same test in the Windows job (`:media:desktopTest --tests "*DenoiseTest*"`), with a Windows path (`C:` escaped) | checked in CI |
| Android — our FFmpeg 9.0.2 build (D-23; native filters are not disabled) | CI greps the filter's name in `libffmpeg.so` (the arm64 binary cannot run on the x86 runner); the on-device Self-test runs it in N-11b | checked in CI |

`arnndn` is native FFmpeg code (no external library), so nothing is added to any build.

## The model (`config/denoise/`)

`rnnoise-std.rnnn` — the model originally bundled with Xiph's RNNoise (v0.1, 2017) in the text format `arnndn` reads,
from `github.com/richardpl/arnndn-models` (`std.rnnn`), 302 903 bytes, SHA-256 `6b8943dc…faeb294` (pinned by the test;
`.gitattributes` keeps it byte-identical on Windows). Licence: RNNoise's BSD-3-Clause, in `LICENSE-rnnoise.txt` next
to it (to ship with the app's notices). Also measured: Gregor Richards' `cb.rnnn` ("conjoined-burgers", recording
noise; its author says the models are not creative work and not subject to copyright) — slightly less noise removed on
white noise and 0.4 dB quieter voice; the shipped model is `std`, whose licence is a plain BSD text.

## The chain (`media/audio/Denoise.kt`, not in the app yet)

`apad=pad_dur=0.01,arnndn=m=<model>[:mix=<0–1>],atrim=start=0.01,asetpts=PTS-STARTPTS`

- `arnndn` works at 48 kHz (ffmpeg resamples to it) and answers **480 samples (10 ms) late**: measured by
  cross-correlation, lag 480 before, 0 with the pad and trim; the length stays to the sample (8 640 000 → 8 640 000).
- The model path goes through `RenderCompiler.filterPath` (both filtergraph levels); the test uses a folder named
  `model:dir, [x]'s` (Linux) / `model dir, [x]'s` under a `C:` path (Windows).
- Speed: 2.5 s for 180 s of 48 kHz mono on one sandbox core (≈ 72× real time).

## Synthetic voice (the CI test's clip)

Five harmonics of a 140 Hz voice with a slow vibrato, 0.25 s syllables in 1.6 s phrases every 2.5 s (`aevalsrc`),
white noise (`anoisesrc`) added; 10 s. "Gap" = between phrases, "voice" = the syllables' loud middles; AudioCheck =
`AudioMeasure` (pauses ≥ 50 ms below −40 dBFS, loudness).

| Clip | Gap dBFS | Voice dBFS | AudioCheck pauses | LUFS |
|---|---|---|---|---|
| clean voice | (silence) | −13.0 | 3.65 s | −17.4 |
| noise −40 dB | −40.2 | −13.0 | 0 s | −17.3 |
| → Reduce noise (today) | −46.2 | −14.1 | 3.34 s | −18.0 |
| → `afftdn=nf=-25` alone | −52.1 | −13.5 | 3.64 s | −17.4 |
| → **`arnndn` std** | **−62.0** | **−13.0** | 3.60 s | −17.4 |
| → `arnndn` cb | −60.5 | −13.4 | 3.61 s | −17.8 |
| noise −34 dB | −34.1 | −13.0 | 0 s | −17.2 |
| → Reduce noise (today) | −40.2 | −14.1 | 0 s | −18.0 |
| → `afftdn=nf=-25` alone | −46.1 | −13.5 | 3.38 s | −17.4 |
| → **`arnndn` std** | **−56.2** | **−13.0** | 3.54 s | −17.4 |
| → `arnndn` cb | −57.5 | −13.4 | 3.51 s | −17.8 |

The test asserts the −34 dB case loosely (gap ≥ 15 dB lower, voice within 1.5 dB, no delay, length kept, AudioCheck
< 0.5 s of pauses before and ≥ 2.5 s after, loudness within 1.5 LU), so other ffmpeg builds pass on the same clip.

## Film excerpt (real speech over music)

Tears of Steel (Blender Foundation, CC BY 3.0) 0:30–3:30, mono 48 kHz, with white (−38 dB), pink (−35 dB) or brown
(−32 dB) noise added; the English subtitles give the dialogue's times (19 lines, 37 s). Floor = the 10th percentile of
50 ms levels.

| Clip | Floor dBFS | LUFS | In dialogue dB | Outside dB | AudioCheck pauses |
|---|---|---|---|---|---|
| original | −35.3 | −20.3 | −18.3 | −21.5 | 0 s |
| original → `arnndn` std | −72.5 | −21.0 | −20.8 | −31.5 | 121 s |
| pink −35 dB | −32.1 | −20.6 | −18.2 | −21.3 | 0 s |
| → Reduce noise (today) | −33.1 | −19.1 | −17.0 | −20.0 | 0 s |
| → **`arnndn` std** | **−73.1** | −19.9 | −20.1 | −32.4 | 134 s |
| → `arnndn` cb | −62.0 | −21.3 | −20.8 | −27.1 | 78 s |
| → `arnndn` std, mix 0.7 | −42.3 | −22.1 | −19.7 | −29.0 | 0 s |
| white −38 dB → std | −74.0 | −20.6 | −19.9 | −30.9 | 116 s |
| brown −32 dB → std | −73.0 | −19.3 | −20.4 | −33.5 | 146 s |

Read: the added noise is gone (floor −32 → −73 dB) and the dialogue loses about 2 dB, but the film's music and
effects outside the dialogue lose about 11 dB — two thirds of the excerpt become "pauses". `mix=0.7` keeps more of the
rest (floor −42 dB). Today's Reduce noise hardly changes the floor here (−32 → −33 dB) and its compressor makes
everything 1.5 LU louder.

## Decision for N-11b

- Flag `labs.denoise` (off; deleted by Phase 15 F5 U-6e — always offered now, D-194). In **Voice & Audio → Clean up sound**, Reduce noise gets a choice **Speech (RNNoise)**
  next to today's filter, only when the ffmpeg build has `arnndn` (`FfmpegCapabilities.hasArnndn`); the same choice
  for recorded narration / dub takes where Reduce noise is offered. Never on a Movie Recap's film sound or a music
  bed. Before / After uses the existing preview.
- Ship the model as data like `config/tools.json` (desktop resource, Android asset), copied once to the app's data
  folder and passed by path; the licence goes into the app's notices. The Android Self-test runs `arnndn` once.
- Default `mix` 1.0 for speech; no other knob in N-11b.

*As implemented (N-11b, D-187)*: Clean up sound only — the switch **Speech (RNNoise)** under Reduce noise; the render's
Voice polish for recorded takes waits for N-11c (the render package must carry the model). The model is a desktop
resource and an Android asset, copied once to `<app dir>/denoise/` and SHA-256-checked; the Android Self-test runs
`arnndn` on 2 s of its test song.
