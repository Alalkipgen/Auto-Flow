# Burned-in subtitles → cues — spike (N-9a)

Phase 14, next-level §10 N-9: subtitles burned into the picture become editable cues — Gemini vision on the bottom
≈ 32 % of the frame, deduped. Same on Android, Windows and Linux; judged by numbers against a known `.srt`, not by eye
(D-136). Decision: D-189.

## How it works

1. **Sheets** (`media/ocr/OcrSheets`, one ffmpeg command): `fps=2:round=up` (strip *n* = the frame on screen at
   exactly *n* ÷ 2 s) → `crop` the bottom 32 % → `scale=768:-2` → `tile=1x10` with 6 px magenta lines → one JPEG per
   10 frames (5 s of video). Only the band that can hold a subtitle is sent.
2. **Reading** (`ai/ocr/SheetOcr`, `GeminiOcrProvider`): one request per sheet — the picture, then the prompt (the
   layout; write each strip's subtitle exactly as shown, never translated or corrected; `""` = none). The shared
   answer rules (§6.7): every strip once; a repair sends the same picture and asks only the missing strips.
   Temperature 0; the service's own picture resolution; the models of `text.candidates` with the thinking levels of
   `watch.thinking` (the minimal levels P13-0b measured).
3. **Cues** (`core/subtitles/OcrCues`): the same line on consecutive frames (CER ≤ 0.25 both ways) = one cue; one stray
   blank or misread frame inside a line is absorbed; one unreadable frame bridged, two end the cue; a cue spans half a
   step either side of its frames; its text = the reading seen most often.

At 2 fps a cue's edges are known to ± 0.25 s by construction; 1 fps halves the requests but doubles that.

## The bench (one live run, `live-ai.yml` suite `ocr-subtitles`)

`OcrSubtitlesLiveTest`: *Tears of Steel* (Blender Foundation, CC BY 3.0; the 720p film the watch bench uses) with its
English subtitles (`TOS-en.srt`, 76 cues, all within the first 9 ½ minutes) burned in by our own `SubtitleBurn` — the
app's default Clean look (thin outline, no box), Medium size, every cue whole — then encoded with x264 (CRF 20), so the
reader sees compressed video as it would in a real file. The first 570 s → 114 sheets → one request each. **1 fps** is
scored from the same answers, every other reading — no extra request. Tokens are counted against the 250 000 cap
(spec limit 300 000); no sheet is sent that could pass it (1.5 × the most a sheet took so far).

Scoring (`OcrBench`, unit-tested): a subtitle is **found** when an OCR cue overlapping it in time reads it with CER ≤
0.25 (each cue used once, best first); tags like `<i>` are taken out of the `.srt` first. Output: the report, both
`.srt` files, every reading (`reads.csv`), every sheet.

## Criteria (set before the run)

A rate **passes** when all of these hold:

1. **recall** — at least 95 % of the subtitles are found;
2. **precision** — at least 90 % of the OCR cues are subtitles (not the film's own text, not a split line);
3. **text** — the mean CER of the found subtitles is at most 0.05;
4. **timing** — the start and the end errors each have a median of at most 0.30 s and a 90th percentile of at most
   0.60 s.

**Decision:** N-9b (`labs.ocrSubtitles`, off) reads at the lowest rate that passes (1 fps if it does, else 2 fps). If
neither passes, there is no N-9b: N-9 stays a spike and the numbers go to the owner as an Open Question. The numbers of
the run go below, criteria unchanged.

## Run

Run [46697280910](https://github.com/Alalkipgen/Auto-Flow/actions/runs/46697280910) (`live-ai.yml`, suite
`ocr-subtitles`, primary key), 2026-12-01: 114 sheets, 114 requests, no repair, no strip left unread; **167 740**
Gemini tokens of the 250 000 cap (prompt 141 702, output 26 038, thinking 0) — ≈ 176 600 per 10 min of video, ≈ USD
0.11 per 10 min at the paid price on the day. Every sheet was answered by the last of the three `text.candidates`
(the provider moves on when a model does not answer; the run does not say why the first two did not). The test took
16 ½ min on the runner, burn and encode included. The bench's own report, both `.srt` files, every reading and two
sheets are in [`ocr-subtitles/`](ocr-subtitles/ocr-subtitles.md) (the other 112 sheets stay in the run's artifact).

| fps | subtitles | OCR cues | found | recall | precision | text CER | start error median / p90 | end error median / p90 | verdict |
|---|---|---|---|---|---|---|---|---|---|
| 2 | 76 | 78 | 76 | 100.0 % | 97.4 % | 0.000 | 0.25 / 0.25 s | 0.25 / 0.25 s | **pass** |
| 1 | 76 | 77 | 76 | 100.0 % | 98.7 % | 0.000 | 0.50 / 0.50 s | 0.50 / 0.50 s | fail: median start / end error 0.50 s > 0.30 s |

By criterion (unchanged):

1. Recall ≥ 95 %: every subtitle was found at both rates (76 / 76) — pass.
2. Precision ≥ 90 %: the only extra cues are the film's own text — the opening "This film is supported by the
   Netherlands Film Fund" (both rates) and one frame of a screen at 1:19 ("ROB / K / PANIC IN TH / CIVILIAN FAC",
   2 fps only) — 97.4 % and 98.7 %, pass.
3. Text CER ≤ 0.05: every found subtitle was read exactly (mean CER 0.000) at both rates — pass.
4. Timing (median ≤ 0.30 s, p90 ≤ 0.60 s): 2 fps passes (0.25 / 0.25 s both ways); 1 fps fails on the median (0.50 s).

**Verdict:** 2 fps passes every criterion, 1 fps fails on timing. By the rule fixed before the run, **N-9b reads at
2 fps** (`labs.ocrSubtitles`, off).

What the numbers show (observations, not new rules):

- The timing errors are almost all the same size because 73 of the 76 subtitles in `TOS-en.srt` start and end on a
  half second. At 2 fps a cue then begins and ends exactly half a step (0.25 s) early; at 1 fps a whole-second edge is
  0.50 s off and a half-second edge 0. Subtitles that start at any time would spread between minus and plus half a
  step instead, so 1 fps might pass on another film — this run cannot show it, and the result stands.
- One cue is 0.75 s early ("Come on!" at 8:13): on that sheet the model gave the text to the strip above the one it
  was on (the picture shows it on strips 7–8, the answer put it on 6–7). It was still found and read exactly.
