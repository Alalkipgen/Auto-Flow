# G-SEP — on-device vocal separation (Phase 15 F3d)

Spec ([v1-final-plan](../specs/v1-final-plan.md) §7): "on-device ASR over the music stem hears ≤ 5 % of the words;
loudness ±1 LU; no clipping; 10 min ≤ 10 min on the phone". This page fixes how each part is measured **before** the
run (R-5); the run's report is added below it unedited. One fix round is allowed after a fail (R-1); if it still fails,
`SherpaSeparation`, the C API library and the model entry are deleted and Dubbing keeps "the original at 15 %".

## Engine (F3d-1)

Spleeter 2-stem (Deezer, MIT), sherpa-onnx's int8 export (two 26 MB models, mirrored on `models-1`, pinned in
`config/models.json` → `onDevice`, task `separation`), run by sherpa-onnx 2.0.1's **C API** — its Java API has no
separation (Q-70 (a), D-211). `libsherpa-onnx-c-api` comes from the same release (Linux / Windows: its library
archive, pinned by SHA-256 in `gradle/verification-metadata.xml`; Android: the AAR already pinned) and links to
`libonnxruntime.so` / `onnxruntime.dll` by name; it is loaded only after the Java API has loaded that runtime, so the
loader reuses it — the release's runtime is the same file byte for byte, and `SherpaSeparationTest` checks one runtime in
the process. `SeparationWindows` (`:core`) walks a film through 30 s windows with 2 s of sound (silence beyond the ends)
each side and keeps only the middles: the engine's output is wrong for the first and last few thousand samples it is
given (peaks of 1 000 × full scale on a raw run), and memory stays flat for any length.

**Before the gate.** The only choice made was the model's precision, on **Sintel** (not the gate film), 600 s, with
the measures below (ASR language `auto`): int8 left 4 of 97 words (4.1 %) and −0.7 LU where nobody speaks; fp32 5 of 97 (5.2 %) and
−1.0 LU, at the same speed (≈ 46 s per 10 min on 2 cores) → int8, half the download. Nothing else is tuned. Sintel's own
sound peaks at +4.5 dBFS when decoded to float — why "no clipping" is judged against the source.

## G-SEP criteria (set before the run)

Material: **Tears of Steel** (CC BY 3.0, the film of the watch, OCR and cost benches), its first **600 s**, decoded as
the app decodes it (ffmpeg, stereo, 44.1 kHz, float); its speech times from `TOS-en.srt`. Engine and path as above
(`SherpaSeparation` through `SeparationWindows`, 2 threads). Each criterion must pass:

1. **Words left ≤ 5 %.** `SherpaSpeech` (SenseVoice + Silero VAD, the app's settings, language `en` — the film's) on the
   music stem and on the original sound, both mixed down to 16 kHz mono as the app does; words counted the same way for
   both (Latin words and numbers, plus one per CJK, kana or Hangul character). words(music stem) ≤ 5 % of
   words(original). Words the engine invents on music count against the stem.
2. **Loudness ±1 LU.** Where nobody speaks — outside every subtitle widened by 0.5 s each side, stretches ≥ 1 s — the
   music stem's integrated loudness (EBU R128, ffmpeg `ebur128`) is within ±1 LU of the original's over the same
   stretches: the music and effects keep their level.
3. **No clipping.** The music stem has no more samples at or over full scale (|x| ≥ 1.0) than the original sound has —
   separation adds no clip (if the source has none, the stem has none).
4. **Speed.** 10 min of sound separated in ≤ 10 min on the phone — PHONE_PENDING (owner QA, as G-ASR); the runner's time
   is recorded.
5. **Length.** 45 min of sound (Dubbing's longest source; the film's 10 min looped) in one run without a crash; peak
   memory recorded.

Pass → F5 offers separation: Dubbing's default "remove the original voices, keep music & effects" (the original at 15 %
stays as the fallback), Recap's music bed, a Voice & Audio tool. The live suite and the run come with F3d-2.

## Bench (F3d-2)

`SeparationBenchTest` (`:platform` desktop test; no key, no request) runs the criteria above as written; the live
workflow's suite `sep-bench` fetches the film and the models (`tools/ci-on-device-models.sh`) and uploads
`platform/build/sep-bench/` (`sep-bench.md`, `run.json`, both transcripts, 60 s listening samples of the original, music
and voice from 0:20). The test fails only if the bench cannot run; the verdict is the report's.

Dev check of the bench itself (Sintel 600 s, not the gate material; this sandbox, 2 cores): words 6 / 104 (5.8 % — with
language `en`; the F3d-1 dev figure 4.1 % was language `auto`), loudness −0.7 LU, clips 10 130 vs the original's 12 300,
10 min in 45.8 s, 45 min in 212.7 s with peak RSS 1.34 GB both after 10 min and after 45 min (memory flat). Criteria not
changed.
