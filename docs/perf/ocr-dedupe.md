# Burned-in subtitles — visual dedupe before sending (C-1)

Phase 15 F2 (spec [`v1-final-plan.md`](../specs/v1-final-plan.md) C-1, D-194): a strip that shows the same subtitle as
the strip before it is not sent to Gemini — it takes that strip's reading. Before C-1 every strip was read (D-189: one
request per 5 s sheet, 114 requests and 167 740 tokens for 570 s). Same on Android, Windows and Linux: pure Kotlin
(`core/subtitles/OcrDedupe`) and the shared ffmpeg command (`media/ocr/OcrSheets.scanArgs`).

## How it works

1. **Scan** (no request): ffmpeg takes the same strips as the sheets (`fps=2:round=up`, the bottom 32 %) as 8-bit gray,
   in 60 s parts (`VideoOcr.SCAN_CHUNK_MS`) so the file stays small. Size (`OcrDedupe.size`): the video's short side at
   267 px — the bench film (1280 × 534) at half size — so subtitle strokes, which follow the video's height, are as thick
   as where they were tuned: 640 × 84 for the film, 474 × 84 for any 16∶9 video, 266 × 150 for a 9∶16 phone video.
2. **Strokes** (`OcrDedupe.mask`): a pixel ≥ 180 with a pixel ≥ 110 darker within 2 px on *both* sides (left and right,
   or above and below) — the thin bright lines of subtitle text with their outline or shadow. Most of a moving picture
   behind the text has no such lines, so it barely changes the mask.
3. **Runs**: a strip joins the run of the strip before when ≥ 70 % of each one's stroke pixels has a stroke pixel within
   1 px in the other (or both have < 8 stroke pixels: no subtitle). A run is at most 20 strips (10 s), so a subtitle the
   strokes miss is still looked at every 10 s.
4. **Read**: only the first strip of each run goes on a sheet (`OcrSheets.args(…, picks)`: `select` of those frames,
   still 10 per sheet, magenta lines, our own times). Every strip then takes its run's reading and `OcrCues` makes the
   cues exactly as before.
5. **Blind fallback**: when a strip the scan called empty (< 8 stroke pixels) is read *with* text, the strokes cannot see
   this video's subtitles (thin, low-contrast or coloured-on-light text); from then on every strip is read (the old
   D-189 path). Nothing is missed; it only costs what it cost before C-1.

## Bench (offline, no request)

*Tears of Steel* (Blender Foundation, CC BY 3.0), the first 570 s, its English `.srt` burned in by ffmpeg `subtitles`
(libass) in five styles, as the film (1280 × 534) and stretched to 16∶9 (1280 × 720, where libass draws the text 35 %
larger); 1 140 strips at 2 fps, 272 of them with a subtitle, 76 cues. "Errors" = a strip that took the reading of another
cue (or of none); "missed" = a cue none of whose strips is read. Ideal (one strip per change) = 143.

| Style (`force_style`) | Film, 640 × 84: strips sent | 16∶9, 474 × 84: strips sent | Errors | Missed |
|---|---|---|---|---|
| Clean (default) | 422 (37 %) | 433 (38 %) | 0 | 0 |
| Huge bold (`FontSize=36,Bold=1,Outline=3`) | 421 (37 %) | 433 (38 %) | 0 | 0 |
| Shadow only (`Outline=0,Shadow=2`) | 433 (38 %) | 438 (38 %) | 0 | 0 |
| Big yellow (`FontSize=28,PrimaryColour=&H0000FFFF,Outline=2`) | 418 (37 %) | 433 (38 %) | 0 | 0 |
| Black box (`BorderStyle=3,Outline=4`) | 418 (37 %) | 433 (38 %) | 0 | 0 |

≈ 42–44 requests instead of 114 (−61 to −63 %); the blind fallback never fired. Why the short side: the 16∶9 huge bold
video scanned 640 px wide (640 × 114, strokes 35 % thicker than tuned) had 9 subtitle strips with no stroke seen, 8 wrong
strips and 3 missed cues before the fallback fired — at 474 × 84, none. The Kotlin `OcrDedupe` gives the same numbers as
the prototype on the same strips (≈ 0.3 s for 1 140 strips on the build machine). A looser test (≥ 15 stroke pixels for "a
subtitle") sent 30 % but missed one short cue in the huge bold style, so 8 stays.

## Live run

One run of `OcrSubtitlesLiveTest` (`live-ai.yml` suite `ocr-subtitles`, now scan → dedupe → picked sheets → expand) checks
that the cues still pass D-189's criteria (recall ≥ 95 %, precision ≥ 90 %, CER ≤ 0.05, start / end error median ≤
0.30 s, p90 ≤ 0.60 s) with the fewer requests. `AUTOFLOW_OCR_DEDUPE=off` reads every strip (the D-189 baseline).

Result: see § Run below.

## Run

2026-12-02, `live-ai.yml` run 46947522097 (suite `ocr-subtitles`, primary key), Tears of Steel 570 s, Clean look,
Medium size, 2 fps (1140 strips):

| | D-189 (every strip) | C-1 (dedupe) |
|---|---|---|
| strips read | 1140 | 416 (36 %) |
| requests | 114 | **42** (−63 %), 0 repairs |
| tokens (prompt + output + thinking) | 167 740 | **60 852** (−64 %; ≈ 64 054 per 10 min) |
| price, paid tier | — | USD 0.0506 (≈ 0.0532 per 10 min) |
| recall / precision | 100 % / 100 % | **100 % / 100 %** (76 of 76, no extra cue) |
| text CER | 0.000 | **0.000** |
| start / end error, median / p90 | 250 / 250 ms | **250 / 250 ms** |

Every D-189 criterion still passes at 2 fps; the 1 fps row (every other strip) fails on timing as before (500 ms), so
2 fps stays. Models that answered: gemini-3.5-flash 16, gemini-3.5-flash-lite 25, gemini-flash-latest 1 (the free
tier's per-minute limit moved requests along the chain; every answer was usable). Live runs used in Phase 15: 1.
