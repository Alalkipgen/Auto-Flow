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

Not run yet (the run follows this PR).
