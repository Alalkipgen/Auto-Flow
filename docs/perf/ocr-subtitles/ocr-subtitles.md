# Burned-in subtitle OCR bench — 2026-12-01

N-9a (D-189). tears_of_steel_720p.mov (Tears of Steel, Blender Foundation, CC BY 3.0), the first 570 s, its English subtitles burned in by `SubtitleBurn`; 1 fps = every other 2 fps reading.

| fps | subtitles | OCR cues | found | recall | precision | text CER | start error median / p90 (ms) | end error median / p90 (ms) | verdict |
|---|---|---|---|---|---|---|---|---|---|
| 2 | 76 | 78 | 76 | 100.0 % | 97.4 % | 0.000 | 250 / 250 | 250 / 250 | pass |
| 1 | 76 | 77 | 76 | 100.0 % | 98.7 % | 0.000 | 500 / 500 | 500 / 500 | fail: median start / end error 500 / 500 ms > 300 ms |

Requests: 114 (114 of 114 sheets; repairs 0); strips not read: 0.
Tokens: prompt 141702, output 26038, thinking 0 — 167740 counted against the 250000 cap; ≈ 176568 per 10 min of video.
Price (paid tier, https://ai.google.dev/gemini-api/docs/pricing as of 2026-12-01): USD 0.1076 — ≈ USD 0.1133 per 10 min.
Models tried in order: gemini-3.5-flash, gemini-flash-latest, gemini-3.5-flash-lite; models that answered: {gemini-3.5-flash-lite=114}; thinking asked: gemini-3.5-flash minimal, gemini-flash-latest low, gemini-3.5-flash-lite minimal.

**Decision rule (N-9a):** N-9b reads at the lowest rate that passes every criterion; none → no N-9b. Result: **2 fps passes** → N-9b at 2 fps.

## 2 fps — subtitles not found (0)


## 2 fps — cues that are no subtitle (2)

- 00:00:19,250 This film is supported by / the Netherlands Film Fund
- 00:01:19,250 ROB / K / PANIC IN TH / CIVILIAN FAC

## 1 fps — subtitles not found (0)


## 1 fps — cues that are no subtitle (1)

- 00:00:19,500 This film is supported by / the Netherlands Film Fund

## Notes

- Burned with DejaVu Sans (DejaVuSans.ttf), Clean look, Medium size; 76 subtitles in the first 570 s; 114 sheets of 10 strips at 2.0 fps (768 px wide, bottom 32 %).
