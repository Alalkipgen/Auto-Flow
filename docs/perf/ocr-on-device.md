# Burned-in subtitles on the device (F4)

Phase 15 F4 (spec [`v1-final-plan.md`](../specs/v1-final-plan.md) §3 item 2, D-194 condition (c)): RapidOCR / PP-OCR
ONNX models (Apache-2.0) only if they run on the ONNX Runtime that sherpa-onnx already ships, on Android, Windows and
Linux — no second runtime. Gemini OCR with C-1 ([`ocr-dedupe.md`](ocr-dedupe.md)) stays either way.

## Spike (F4a, 2026-12-03)

sherpa-onnx 2.0.1 (D-206) ships ONNX Runtime **1.28.2** (`GetVersionString`): `libonnxruntime.so` on Linux x64 and
Android arm64-v8a (soname `libonnxruntime.so`, symbol version `VERS_1.28.2`), `onnxruntime.dll` on Windows x64.

| Way | Linux x64 | Windows x64 | Android arm64-v8a | |
|---|---|---|---|---|
| ONNX Runtime's Java package (Maven `onnxruntime` / `onnxruntime-android` 1.28.0) bound to sherpa-onnx's library | ✗ its JNI library needs `libonnxruntime.so.1` and the symbol version `VERS_1.28.0`: `dlopen` fails with "version `VERS_1.28.0' not found" (tried, with sherpa-onnx's library under that name) | ✓ in theory (DLLs import by name, no versions) | ✗ the same `VERS_1.28.0` need (bionic checks it too) | not shared |
| The Java package with its own runtime | a second runtime: + 29 MB | + 16 MB | + 24 MB, and two `libonnxruntime.so` cannot both be in one APK | ruled out (D-194) |
| ONNX Runtime's **C API** on the library sherpa-onnx loaded (JNA) | ✓ tried | ✓ (`windows` job) | ✓ the same library (static check in the `android` job; phone QA runs it) | **shared** |

Maven Central has no 1.28.2 Java package (1.27.0, 1.28.0, 1.29.0 … 1.32.0), and every version asks for its own
`VERS_` tag, so the Java package can never bind to the copy sherpa-onnx ships on Linux or Android.

**The C API way** (`SharedOrt`, `:platform` jvmShared — one Kotlin class for all three): `OrtGetApiBase` is looked up
only in a runtime that is already loaded — `dlopen("libonnxruntime.so", RTLD_NOW | RTLD_NOLOAD)` + `dlsym` on Linux and
Android (the loader matches sherpa-onnx's library by its soname), `GetModuleHandleW("onnxruntime.dll")` +
`GetProcAddress` on Windows — so a second copy can never be loaded, and with none loaded it fails instead of loading one.
`GetApi(28)` gives ONNX Runtime's function table; `SharedOrt` calls 26 of its functions by index (from
`onnxruntime_c_api.h` 1.28; the table only grows, so later runtimes keep them): an environment, a session from the model
bytes (no path encoding to get wrong), a float tensor in, the first output out, every status turned into an
`OrtException`. JNA is already a desktop dependency (D-19); Android adds only JNA's `libjnidispatch.so` (176 KB,
arm64-v8a; the jar's libraries for other systems stay out of the APK).

**Tried** (Linux x64, the build machine): sherpa-onnx's JNI library and PP-OCRv4's Chinese recogniser
(`ch_PP-OCRv4_rec_infer.onnx`, 10.9 MB, Apache-2.0, its 6 623 characters in the model) in one process, through the C API:
one `libonnxruntime.so` mapped (sherpa-onnx's), version 1.28.2, and four rendered subtitle lines (white text with a black
outline on a picture) read exactly — 你好，今天我们去看电影吧 / Where are you going tonight? / 他说：“我不知道。” /
第3集 2026年. A prototype, not a gate.

**In CI:** `SharedOrtTest` on the Linux `check` job and the Windows job — version 1.28.2, one runtime in the process
(Linux `/proc/self/maps`, Windows the module list), a tiny model written by the test (`Relu(x) × 2`, a dynamic width)
run twice, and errors (bad model bytes, a wrong rank, a closed model) as exceptions, not crashes. The `android` job checks
the APK: one `lib/arm64-v8a/libonnxruntime.so` that exports `OrtGetApiBase`, no second binding, JNA's `libjnidispatch.so`.

**Result: one runtime on all three platforms → F4 goes on** (D-207): the engine and G-OCR next (F4b), ship or delete by
G-OCR (R-1).

## Engine (F4b, 2026-12-03)

**Model:** PP-OCRv5 mobile (PaddleOCR, Apache-2.0) in RapidOCR's ONNX export (`RapidAI/RapidOCR` v3.10.0) — the
detector (4.8 MB) and one recogniser (16.6 MB) for Simplified and Traditional Chinese, English and Japanese (18 383
characters; PP-OCRv4's, tried in the spike, has 6 623 and no Japanese). Mirrored unchanged on `models-1` with
PaddleOCR's `ppocrv5_dict.txt` (the same characters as the model's own metadata) and pinned in `config/models.json` →
`onDevice` (`pp-ocrv5-mobile`, task `ocr`, size + SHA-256; Apache-2.0 text already there, `PaddleOCR-LICENSE.txt`).
`languages` lists only what G-OCR judges (zh, en). Downloaded on demand like the speech pair (D-205); not offered yet.

**Steps** (`PpOcr`, `:core`, shared Kotlin, no picture library): the strip at a multiple of 32 each way (at most
1280 px), ImageNet-normalised → detector → probability map > 0.3, 4-connected regions with mean ≥ 0.6, grown by DB's
unclip (area × 1.5 / perimeter) into upright boxes ≥ 8 px high → each box 48 px high, its width in proportion →
recogniser → greedy CTC, a box kept at mean confidence ≥ 0.5 → boxes on one row joined left to right, rows by `\n`.
`PaddleOcr` (`:platform` jvmShared — Android, Windows, Linux) runs both models on `SharedOrt` (sherpa-onnx's runtime,
D-207), loads them on first use (≈ 21 MB), one read at a time, and `from(store, catalog)` is null until the model is
downloaded and checked.

**Tests:** `PpOcrTest` (the steps on made-up maps and pictures) and `PaddleOcrTest` with the real models on the
`on-device` job (Linux) and the Windows job: drawn subtitle bands — white text, black outline, dark noise, 1280 × 170 —
read exactly (letters and digits): "Where are you going tonight?", 你好，今天我们去看电影吧, two lines 第3集 2026年 /
He said: "I don't know.", and an empty band. Build machine: ≈ 0.2–0.3 s a strip once loaded (1.7 s with the load).

## G-OCR criteria (F4b, set before the run)

Spec §7: recall ≥ Gemini − 3 points; timing ±250 ms. Fixed here before the F4c run and not changed after it.

**Material.** *Tears of Steel* 720p (CC BY 3.0; the film of N-9a and C-1), the first 570 s, its subtitles burned in by
our own `SubtitleBurn` as in `OcrSubtitlesLiveTest` (Clean look, Medium size, every cue whole, x264 CRF 20), in two
languages: **en** — `TOS-en.srt` (76 cues); **zh** — Blender's Simplified Chinese `TOS-CH.srt` (77 cues; its misplaced
cue numbers and the one time without milliseconds repaired, the text unchanged), burned with Noto Sans CJK SC installed
on the runner.

**Both engines on the app's path:** the same 2 fps strips (`fps=2:round=up`, bottom 32 %), the same C-1 scan
(`OcrDedupe`: the first strip of each run is read, the blind fallback as in the app), `OcrCues`, and `OcrBench`'s
scoring (a subtitle is found when a cue overlapping it reads it with CER ≤ 0.25; punctuation and spaces aside).
On-device: `PaddleOcr` reads each picked strip's band at the film's width (1280 px), no request. Gemini, as the app
runs it (any model of its chain): **en** = the C-1 live run 46947522097 (recall 100 %, precision 100 %, text CER
0.000, start / end error median and p90 250 ms) — no new request; **zh** = one Gemini pass in the same live run
(≈ 42 requests, ≈ 61 000 tokens; cap 250 000), run once — a fix round's re-run reuses it (the same burn). If that
pass cannot be run or leaves more than 10 % of its sheets unanswered, zh is judged against N-9a's recall floor (95 %)
instead.

On-device **passes a language** when all of these hold:

1. **recall** ≥ Gemini's recall − 3 points (en: ≥ 97.0 %);
2. **timing** — ≥ 90 % of the found subtitles start within ±250 ms of the `.srt`, and ≥ 90 % end within ±250 ms (at
   2 fps an edge is up to half a step off by construction; Gemini en passes this);
3. the floors N-9a set for a usable `.srt`: **precision** ≥ 90 % and the found subtitles' mean **text CER** ≤ 0.05.

Information only: strips read, runner time per 10 min of video, peak memory; phone speed PHONE_PENDING until owner QA.
On-device OCR sends no request (G-COST).

**Decision.** A language that passes is offered on the device in F5 U-1 (Source card: On-device, free, first; Gemini
as the more accurate choice). A language that fails gets one fix round tuned on other material (never this film;
criteria unchanged, R-1), else it stays on Gemini + C-1. If no language passes after that, `PaddleOcr`, `PpOcr` and the
model entry are deleted (R-1); Gemini OCR with C-1 stays either way.

**Before the run.** The thresholds are PaddleOCR's defaults (0.3, 0.6, 1.5) and two floors set with the code
(confidence 0.5, 8 px). A Python prototype of the same steps read the first 120 s of a zh burn of this film (13 cues,
all found) while the engine was written, and the bench harness (F4c) was smoke-tested on the first 120 s of both burns
without Gemini; it showed the engine also reading the film's own text in the band (the opening credit, screen labels),
which costs precision. Nothing — engine, thresholds or criteria — was changed after either; the 570 s run is the gate.

## The bench (F4c, live suite `ocr-bench`)

`live-ai.yml` suite `ocr-bench`: the film and `TOS-en.srt` as for N-9a, the OCR model from `models-1`, Noto Sans SC
(SIL OFL; fetched at a pinned commit and checked by SHA-256, CI only) and `tools/ocr-bench-zh.srt` (Blender's
`TOS-CH.srt`, CC BY 3.0, repaired as above). Then three steps:

1. `:platform` `OnDeviceOcrBenchTest` (no request): per language the burn, the C-1 scan, `PaddleOcr` on the picked
   strips (the band streamed from ffmpeg as RGB at 1280 × 170), each strip taking its run's reading →
   `platform/build/ocr-bench/<lang>/` (`reads.csv`, `run.json`: strips read, time, peak memory).
2. `:ai` `OcrSubtitlesLiveTest` on the **same zh burn** (`AUTOFLOW_OCR_SRT`, `AUTOFLOW_OCR_BURNED`): the Gemini pass, as
   the app runs it (C-1) → `ai/build/ocr-subtitles/` (+ `run.json`: sheets, unanswered, tokens).
3. `:ai` `OcrGateLiveTest` (no request): `OcrCues` (2 fps) and `OcrBench` on every reading, judged by `OcrGate` →
   `ai/build/ocr-gate/ocr-gate.md`. The maths: `OcrGateTest`.

## Run (F4c, 2026-12-03)

Run [47072783133](https://github.com/Alalkipgen/Auto-Flow/actions/runs/47072783133) (`live-ai.yml` suite `ocr-bench`,
second key): the first 570 s, 2 fps (1 140 strips a language). Gemini zh: 43 requests, no repair, nothing unanswered,
**63 064 tokens** (all 43 sheets by gemini-3.5-flash-lite), so zh's bar is its recall − 3 points. Full report:
[`ocr-on-device/run-47072783133.md`](ocr-on-device/run-47072783133.md).

| lang | engine | subtitles | cues | found | recall (bar) | precision | text CER | starts / ends ±250 ms | verdict |
|---|---|---|---|---|---|---|---|---|---|
| en | Gemini (C-1 run 46947522097) | 76 | 76 | 76 | 100.0 % | 100.0 % | 0.000 | 100 / 100 % | baseline |
| en | on-device | 76 | 88 | 74 | 97.4 % (≥ 97.0) ✓ | **84.1 %** ✗ | 0.006 ✓ | 100 / 100 % ✓ | **FAIL** |
| zh | Gemini (this run) | 77 | 78 | 76 | 98.7 % | 97.4 % | 0.001 | 100 / 100 % | baseline |
| zh | on-device | 77 | 94 | 75 | 97.4 % (≥ 95.7) ✓ | **79.8 %** ✗ | 0.004 ✓ | 100 / 96 % ✓ | **FAIL** |

By criterion (unchanged): recall, timing and text pass in both languages; **precision fails in both** — en 84.1 % and
zh 79.8 % < 90 %. Verdict: **G-OCR fails for en and zh**; by the rule fixed before the run each gets one fix round on
other material, else on-device OCR is deleted (R-1).

What the numbers show (observations, not new rules):

- Every extra cue is text the film itself shows in the band, which Gemini's prompt leaves out and the engine reads:
  the opening credit (also Gemini's one extra), screen labels (`GLOBAL`, `80:E`, `DT08`, `AG`), a blurred caption
  (`(asiomlantad)`), lone letters and digits. Twice such text shared a row with a subtitle and spoiled it beyond the
  0.25 match (zh 0:50 `00:03:1 机器人记忆同步完成，锁定 OV`; zh 3:21 `11 / 好，太棒了。`) — both of zh's misses (en's two: `No0000!` for Nooooo!, `'m-` for I'm-).
- The text itself is nearly exact (CER 0.006 / 0.004: `Lhave`, `onel`, `碎屍` for 碎尸).
- The blind fallback fired in both (en at strip 737, zh at 634: text where the scan saw none — the screen labels), so
  639 / 705 of 1 140 strips were read. Runner (4 cores, 2 threads): ≈ 48 s per 10 min of video, scan included; peak
  RSS 396 / 518 MB. Phone PHONE_PENDING. No request (G-COST: 0).

## Fix round (F4d, 2026-12-03)

One fix round, as fixed before the F4c run: keep only the lines that look like the film's subtitles, tuned on other
material, then the on-device half re-run on the same burns and judged by the same criteria and bars.

**The engine gives lines, not rows.** `OnDeviceOcr.lines()` returns each line with its box, its text height (the
detector's kernel, `core`) and its confidence; boxes on one row further apart than 1.5 × the taller core are separate
lines (a screen label beside a subtitle is no longer joined to it). `read()` is unchanged for every other caller.

**The filter (`SubtitleLines`, shared Kotlin).** The film says what its subtitle lines look like: the letter-weighted
median centre and text height of all its lines with ≥ 2 letters. When at least half its letters stand within 0.04 of the
width of that centre, the film's subtitles are centred, and **a line off that centre is never a subtitle**. Any other
line is dropped only on **two** of: text height outside 0.6–1.35 × the film's; fewer than 2 letters (CJK characters are
letters); confidence < 0.7; seen in fewer than 2 strips in a row (one alone never drops a line — a short reply such as
`谢谢` is big and short, a new line is seen once). A film whose subtitles are not centred is not judged by place.

**Dev set (never Tears of Steel).** Sintel (Blender, CC BY 3.0), its first 750 s at 1280 × 544, with its own 26
subtitle lines (the film's English and Traditional Chinese tracks, `tools/ocr-dev/sintel-en.srt` / `sintel-zh-hant.srt`;
zh folded to Simplified; short replies and two-line cues among them) shown one after another by a seeded generator
(`ocr-dev-set.py`: 183 en / 176 zh cues) and 236 made-up pieces of film text burned with them (`signs.ass`: signs and
codes left, right and centred, Chinese signs, lone letters and digits, some on a subtitle's row) — far more film text
than Tears of Steel shows. `:platform` `OnDeviceOcrDevTest` burns and reads them as the bench does (the same code path,
`OnDeviceOcrBenchTest.run`); `:ai` `SubtitleLinesTuneTest` scores a grid (2 fps, `OcrCues`, `OcrBench`; 240 tunings) from the read lines.

| dev set (Sintel 750 s) | en found / cues | en recall · precision | zh found / cues | zh recall · precision |
|---|---|---|---|---|
| no filter | 167 / 377 | 91.3 % · 44.3 % | 150 / 451 | 85.2 % · 33.3 % |
| best dev precision (centre 0.03, 3 letters, conf 0.8, 3 strips) | 173 / 217 | 94.5 % · 79.7 % | 160 / 209 | 90.9 % · 76.6 % |
| **frozen** (above) | 178 / 230 | **97.3 % · 77.4 %** | 173 / 233 | **98.3 % · 74.2 %** |

The filter raises recall as well (film text on a subtitle's row no longer spoils it). The defaults are the lenient end of
the best tunings — more recall than the strictest, 2–3 points of dev precision less — because G-OCR's en recall has the
least room (97.4 % vs 97.0 %). What the dev set still lets through is mostly made-up text standing at the subtitles'
centre (by design no rule can tell a centred sign from a subtitle by place) and lines split by a sign drawn over
them; a "subtitle slot" rule (the band's lowest rows) was left out — two-line Chinese cues stack 2.9 cores apart, too
close to a sign above. Parameters frozen before the re-run; nothing is changed after it.

## Re-run (F4d, 2026-12-03)

Run [47094351526](https://github.com/Alalkipgen/Auto-Flow/actions/runs/47094351526) (`live-ai.yml` suite `ocr-fix`): the
same burns, the same path, `SubtitleLines` at the frozen defaults; no request (zh's bar from run 47072783133). Full
report: [`ocr-on-device/run-47094351526.md`](ocr-on-device/run-47094351526.md).

| lang | engine | subtitles | cues | found | recall (bar) | precision | text CER | starts / ends ±250 ms | verdict |
|---|---|---|---|---|---|---|---|---|---|
| en | on-device, F4c (no filter) | 76 | 88 | 74 | 97.4 % | 84.1 % | 0.006 | 100 / 100 % | fail |
| en | on-device + `SubtitleLines` | 76 | 75 | 73 | **96.1 % (≥ 97.0) ✗** | 97.3 % ✓ | 0.001 ✓ | 100 / 100 % ✓ | **FAIL** |
| zh | on-device, F4c (no filter) | 77 | 94 | 75 | 97.4 % | 79.8 % | 0.004 | 100 / 96 % | fail |
| zh | on-device + `SubtitleLines` | 77 | 76 | 76 | 98.7 % (≥ 95.7) ✓ | 100.0 % ✓ | 0.003 ✓ | 100 / 98.7 % ✓ | **PASS** |

Verdict by the criteria fixed before F4c (unchanged): **G-OCR passes for zh** — on-device OCR (engine + `SubtitleLines`
as run here) is offered for burned-in Chinese subtitles in F5 U-1; **en fails** on recall by one subtitle (73 of 76;
74 would be 97.4 %) and stays on Gemini OCR with C-1. The fix round is spent (R-1): nothing more is tuned for en. The
engine stays (zh passed), so nothing is deleted.

What the numbers show (observations, not new rules): precision rose to 97.3 / 100 %; zh's 0:50 and 3:21 lines, spoiled
in F4c by a screen label on their row, are found. en's new miss is the same 0:50 shot: there the detector drew **one**
box over the screen label and the subtitle (`90-0 Robot's memory synced and locked!`, 2.7 × the film's text height,
centre 0.07 W off), so no row split could part them and the centre rule dropped the line; zh's box of that shot was
dropped the same way (`00:03:1 机器人记忆同步完成，锁定 OV`) — zh's one miss. en's other two misses are F4c's reads
(`No0000!`, `'m-`). Runner unchanged (≈ 48 s per 10 min, peak RSS 399 / 522 MB); phone PHONE_PENDING.
