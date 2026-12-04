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


## Run — 2026-12-03 (F3d-2)

[Live run 47100377576](https://github.com/Alalkipgen/Auto-Flow/actions/runs/47100377576) completed the bench
without an AI request. The workflow succeeded in running the test; the **gate verdict is FAIL**. The uploaded
`live-ai-sep-bench` artifact contains the report, `run.json`, transcripts and listening samples.

| Criterion | Result | Verdict |
|---|---|---|
| Words left ≤ 5 % | 32 / 304 = 10.5 % | FAIL |
| Loudness ±1 LU (33 stretches, 403500 ms) | music −11.8 vs original −11.1 LUFS = −0.7 LU | PASS |
| No added clipping | music 132 vs original 247 samples; 0 non-finite | PASS |
| Phone: 10 min ≤ 10 min | runner 27363 ms for 600000 ms; phone not measured | PHONE_PENDING |
| 45 min, one run | 119070000 frames in 119434 ms; peak RSS 1293616 → 1338488 kB | PASS |

The measured runner speed is not a phone result. The unchanged words bar failed, so separation is **not offered**.
R-1 allows one fix round, tuned only on other material and judged against the original criteria on a new run; if it
fails, remove the separation engine, its C API library and model entry. Dubbing keeps the 15 % original fallback until
a qualifying separation path passes all gates, including phone QA (D-214).

## Fix round (dev) — 2026-12-03 (F3d-3, before any new run)

R-1's one fix round may be tuned only on other material, so every number here is from three other CC films, never
Tears of Steel: **Sintel** (CC BY 3.0, `tools/ocr-dev/sintel-en.srt`), **Elephants Dream** (CC BY 2.5) and **Cosmos
Laundromat** (CC BY 4.0), each its first 600 s, through a Python replica of the bench (sherpa-onnx 2.0.1's Python
package: the same models, 30 s windows with 2 s margins, the level-matched VAD, `VadTuning`, SenseVoice `en`, the same
word count and loudness rule; it gives the Kotlin bench's Sintel figures exactly). Elephants Dream and Cosmos have no
subtitle file, so their "nobody speaks" stretches are taken from the original sound's own transcript. Sandbox, 2 cores.

Words left in the music stem (and loudness where nobody speaks, music − original); no candidate added clipping:

| Candidate | Sintel (104 words) | Elephants Dream (350) | Cosmos (302) | Pooled |
|---|---|---|---|---|
| Spleeter, as gated | 6 = 5.8 %, −0.7 LU | 61 = 17.4 %, −0.3 | 11 = 3.6 %, −0.2 | 10.3 % |
| Spleeter again on its music stem | 6.7 % | 16.3 % | — | — |
| Spleeter, soft mask with power 2 / 4 | 8.7 / 7.7 % | 14.9 / 15.7 % | — | — |
| Spleeter + music 6 / 12 dB lower where the voice stem has speech | — / 3.8 %, −0.8 | 13.4 / 11.4 % | — / 2.3 %, −1.2 | — |
| UVR-MDX-Net 9482 (10 s windows, 1 s margins) | 48 = 46.2 %, −0.2 | 24 = 6.9 %, +0.0 | 166 = 55.0 %, +0.1 | 31.5 % |
| UVR 9482 + 12 dB lower under speech | 23.1 %, −0.4 | 3.1 % | 26.2 %, −1.9 | — |
| **min-spec**: Spleeter ∧ UVR, per STFT bin the quieter | 5.8 %, −0.7 | 8.0 %, −0.3 | 3.3 %, −0.1 | 5.8 % |
| min-spec + 3 dB lower under speech | 5.8 %, −1.0 | 3.7 %, −0.4 | 2.6 %, −0.8 | 3.6 % |
| min-spec + 6 dB lower under speech | 4.8 %, −1.1 | 2.9 %, −0.5 | 1.3 %, −1.2 | 2.5 % |

"Lower under speech": Silero VAD (the app's settings) on the voice stem (original − music), each stretch ±50 ms,
smoothed over 100 ms. Other UVR models: Inst_HQ_4 ran at ≈ 1.3 × real time on 2 cores with 2.1 GB at 6 s windows,
Voc_FT ran out of the sandbox's 4 GB — neither fits a phone. UVR 9482 (MIT; UVR's README asks for credit) is 28 MB and
takes ≈ 220 s per 600 s on 2 cores (Spleeter ≈ 46 s) with a peak RSS of 2.6 GB at 10 s windows (≈ 3.5 GB at 34 s);
min-spec adds an STFT pair. Most words left by every candidate are one-word lines ("The.", "Yeah.", "Oh."): Big Buck
Bunny's original sound (no dialogue) gives 8 such words in 10 min, and 15 of the gate run's 32 words were one-word
lines. That is recorded only; the criteria count them as written.

**Finding.** No candidate passes both words ≤ 5 % and ±1 LU on all three films; the best (min-spec + 3 dB) fails
Sintel's words and sits at Sintel's loudness limit, and it costs ≈ 6 × the time and twice the memory, which puts the
phone criterion at risk. The owner chooses whether to spend the fix round on it or to delete separation now (Q-73,
default: delete). Nothing has been run on Tears of Steel since the gate run.

## Fix round — the candidate and the rule (F3d-3, D-215; fixed before the run)

Owner (Q-73): try both depths, else delete. `VoiceRemoval` (`:core`) is the dev candidate in Kotlin, in two passes with one engine loaded at a time
(both together did not fit 4 GB): Spleeter (30 s windows, 2 s margins) to a scratch file, then UVR-MDX-Net 9482 (8 s
windows, 1 s margins), 2 threads each; `MinSpec` per channel on the
whole film's hop grid (periodic Hann 4096, hop 1024, frames at k × 1024 − 4096, the bin with the smaller magnitude
kept, ties to Spleeter, overlap-added and divided by the window's squared sum); the voice stem = original − music,
mixed down to 16 kHz mono as the app does; `SherpaSpeech.stretchesOf` (Silero VAD on the level-matched copy, the app's
`VadTuning`); `Duck` multiplies the music by 10^(−dB/20) over each stretch widened by 50 ms each side, the gain
averaged over 2 205 × 2 + 1 frames (100 ms). One difference from the Python dev code: outside the film counts as not
lowered (numpy's `convolve(..., 'same')` treated it as silence, which halved the gain in the film's first and last
50 ms). Checked on 90 s of Elephants Dream (2 cores): the VAD finds the same 8 stretches; the
min-spec music and the voice differ from the Python code's by ≤ 5.6 × 10⁻⁶, the lowered music the same apart from the
last 50 ms. A local smoke run of the bench (90 s, the long run 2 min) took 47 s for the 90 s through everything, with a
peak RSS of 3.0 GB while UVR is loaded (Spleeter's pass ≈ 1.4 GB).

`SeparationBenchTest` runs it on Tears of Steel's first 600 s with both depths from one separation and judges each
depth by criteria 1–3 exactly as written above; criterion 5 runs the whole pipeline (both engines, min-spec, VAD,
3 dB) on the 45 min; criterion 4 records the runner's time for the 10 min through everything (both depths) and stays
PHONE_PENDING. **The first depth, in the order 3 dB then 6 dB, that passes 1, 2, 3 and 5 is offered; if neither does,
separation is deleted** (`SherpaSeparation`, `VoiceRemoval`, `OnDeviceSeparation` / `SeparationWindows`, the C API
library and its CI / APK checks, both model entries, the bench and suite `sep-bench`), and Dubbing keeps the original at
15 %. One run; nothing is tuned on its result.

## Run — fix round, 2026-12-03 (F3d-3b)

[Live run 47124554684](https://github.com/Alalkipgen/Auto-Flow/actions/runs/47124554684) (branch
`work/phase-15-sep-fix-bench`, commit 6925ba53) ran the bench once, without an AI request; nothing was tuned on Tears
of Steel before or after it. The uploaded `live-ai-sep-bench` artifact holds the report, `run.json`, the three
transcripts and the 20 s listening samples (original, voice, music at 3 dB and 6 dB). 4 cores, 2 threads per engine.

| Criterion | min-spec + 3 dB | min-spec + 6 dB |
|---|---|---|
| 1 Words left ≤ 5 % (of 304) | 6 = 2.0 % — PASS | 7 = 2.3 % — PASS |
| 2 Loudness ±1 LU (33 stretches, 403500 ms) | −11.9 vs −11.1 LUFS = −0.8 LU — PASS | −11.9 vs −11.1 = −0.8 LU — PASS |
| 3 No added clipping | 117 vs the original's 247; 0 non-finite — PASS | 117 vs 247 — PASS |
| 4 Phone: 10 min ≤ 10 min | runner 127620 ms for 600000 ms (both depths, everything); phone not measured — PHONE_PENDING | (same run) |
| 5 45 min, one run (whole pipeline, 3 dB) | 119070000 frames in 562761 ms; peak RSS 2579896 → 2930620 kB (heap 536 MB) — PASS | — |

**Verdict (D-215): PASS at 3 dB** — the first depth passing 1, 2, 3 and 5; criterion 4 stays PHONE_PENDING (owner
phone QA, as G-ASR). 6 dB also passed but is not used (the rule takes the first). Every word left is a one-word line
("The." ×4, "Yeah.", "Okay." at 3 dB). The loudness and clipping figures are the same at both depths because the music
is lowered only where the voice stem has speech, which lies inside the subtitles' widened stretches that criterion 2
leaves out. Against the gate run (Spleeter alone): words 32 → 6, loudness −0.7 → −0.8 LU, clipped samples 132 → 117;
the cost is the second model (28 MB), ≈ 4.7 × the runner time (27.4 s → 127.6 s per 10 min, both depths) and peak
memory 1.34 → 2.93 GB.

What this means for F5: `VoiceRemoval` at `OFFERED_DB` = 3 dB is the separation the app offers — Dubbing's default
"remove the original voices, keep music & effects" (the original at 15 % stays as the fallback), Recap's music bed and
U-6's vocals / music split. Risks carried to the phone QA: the 10-min speed (the runner's 4 cores took 2.1 min; a phone
is slower and 2 cores took ≈ 4.5 min in the sandbox) and memory (≈ 3 GB peak while UVR is loaded — a phone with less
free memory must be refused before the run, not crash). The lowering also applies under singing, so a song's split gets
it too (Q-73).

## In the app (F5 U-6a, D-217)

`VoiceRemoval` runs as a render-queue task (`voice-removal`, `:platform` `VoiceRemovalRun`): ffmpeg decodes the sound to
44.1 kHz stereo float in a scratch folder, Spleeter's pass and UVR's pass run one engine at a time over it (min-spec),
Silero VAD reads the voice stem at 16 kHz, the music is lowered `OFFERED_DB` = 3 dB where it hears speech, and both stems
are written as AAC 192k m4a to `exports/voice-removal/` (music and effects, voices); the scratch is deleted in every
case. Before any work it refuses a missing model file, free memory under 3 GB, or free storage under 3 × the decoded
sound + 200 MB. `VoiceRemovalRealTest` (the `on-device` CI job, real models, an upstream speech clip over two tones,
20 s): 26.8 s in the 4 GB sandbox, voice file −10.5 dB in the speech and −93.1 dB over the tones alone, music file
−37.9 dB where nobody speaks (the source −37.9 dB), process memory 86 MB before → 2 451 MB peak — the 3 GB bar is that
≈ 2.4 GB increase with ≈ 25 % over. Phone speed and memory stay PHONE_PENDING; a measured phone peak may lower the bar.
