# Reference renders and their AudioCheck report (S-3, Phase 15 F6)

One reference render per flow, made by the end-to-end tests (S-2) with a real ffmpeg and fakes for the AI, and judged
by the app's own AudioCheck (D-141) as a MIX. Nobody listens (D-136): the numbers below are the evidence. The rule is
D-225.

## How

- **Where:** `ReferenceRender.check` (`ui/src/desktopTest/.../ui/e2e/ReferenceRender.kt`), called at the end of
  `RecapEndToEndTest`, `SubtitlesEndToEndTest`, `DubbingEndToEndTest` (Dubbing and Quick Dub), `VoiceAudioEndToEndTest`
  (wav, m4a, Video sound → Add on top) and `MusicVideoEndToEndTest`.
- **Measure:** `AudioMeasure` — one ffmpeg pass (`silencedetect` + the `loudnorm` measure: integrated LUFS, true peak, LRA),
  then the PCM scan for clipped runs (≥ 3 samples at |x| ≥ 0.999).
- **Judge:** `AudioCheck.findings(…, MIX, target)` with `config/audio-check.json`'s defaults:
  - **no clipping** — CLIPPING at 1 run;
  - **no true peak above −1 dBTP** — PEAK;
  - **the loudness target ± 1 LU** — QUIETER / LOUDER, only when the render has a target (today the Recap export's
    `loudnorm`, −14 LUFS). Renders without a target keep the loudness they were made with: it is reported, not judged.
- **Coverage:** every stretch that must be heard — a voice take, a subtitle line, a dub line, a voice part, a placed
  sound, a sung shot — has a mean level above −45 dBFS (`volumedetect` on that stretch).
- **Output:** the render, `<flow>.json` and `<flow>.md` in `ui/build/reference-renders/` (`AUTOFLOW_REFERENCE_DIR` to change
  it). CI uploads the folder as `reference-renders-linux` (`check`) and `reference-renders-windows` (`windows`), both
  run with `AUTOFLOW_EXPECT_FFMPEG=1`, so a missing ffmpeg fails instead of skipping.
- A finding or a silent stretch fails the test.

## Result (local, Linux, ffmpeg 7, 2026-12-03)

| Flow | File | Streams | Length | Loudness | Target | True peak | Clipped runs | Findings | Coverage |
|---|---|---|---|---|---|---|---|---|---|
| Recap | `recap.mp4` | h264 360 × 640 · aac | 12.01 s | −14.18 LUFS | −14 ± 1 LU | −7.81 dBTP | 0 | none | 3 / 3 takes |
| Subtitles | `subtitles.mp4` | h264 640 × 360 · aac | 12.01 s | −21.85 LUFS | none (kept as made) | −14.56 dBTP | 0 | none | 3 / 3 lines |
| Dubbing | `dubbing.mp4` | h264 640 × 360 · aac | 12.01 s | −20.78 LUFS | none (kept as made) | −16.88 dBTP | 0 | none | 3 / 3 dub lines |
| Quick Dub | `quick-dub.mp4` | h264 640 × 360 · aac | 12.01 s | −20.78 LUFS | none (kept as made) | −16.88 dBTP | 0 | none | 3 / 3 dub lines |
| Voice & Audio · wav | `voice-wav.wav` | pcm_s16le | 4.44 s | −19.45 LUFS | none (kept as made) | −14.75 dBTP | 0 | none | 3 / 3 parts |
| Voice & Audio · m4a | `voice-m4a.m4a` | aac | 4.48 s | −19.46 LUFS | none (kept as made) | −14.34 dBTP | 0 | none | 3 / 3 parts |
| Video sound · Add on top | `video-sound-add.mp4` | h264 640 × 360 (copied) · aac | 12.03 s | −17.26 LUFS | none (kept as made) | −7.96 dBTP | 0 | none | 2 / 2 (film alone, voice) |
| Music Video | `music-video.mp4` | h264 1920 × 1080 · aac | 8.00 s | −9.75 LUFS | none (kept as made) | −8.80 dBTP | 0 | none | 2 / 2 shots |

The inputs are synthetic (test tones for the film, the song and the fake voice), so the loudness of renders without a
target says nothing about real material; what the report proves is that every flow's render is whole (length, streams),
heard where it must be, never clipped, and on target where the app sets one. The CI artifacts repeat the table on every
run for Linux and Windows.
