# Cost bench — 10-min reference per flow (Phase 15 F2)

Spec (the v1 plan ([PLAN.md](../PLAN.md)) §4, §6 F2): "a cost bench on a 10-min reference per flow — tokens,
requests and time per flow; the numbers go in DECISIONS". §4's Dubbing figure (≈ 75–85k tokens / ≈ 60 requests today,
target ≈ 15–20k / 10–15) is an estimate "to be confirmed by the F2 cost bench". This page is written before the run
(R-5); the run's report is added below it unedited.

## Method

- **Reference:** the first 600 s of *Tears of Steel* (Blender Foundation, CC BY 3.0, English speech) — the film the
  watch and OCR benches already use (`live-ai.yml` downloads it, size-checked).
- **The app's own code paths**, not a model of them: `GeminiTextProvider` with `text.candidates` and C-3's
  `text.thinking`, `GeminiTranscribeProvider`, `SubtitleTranslator` (C-6 prompt set), `ReadBackReader`,
  `RecapScriptGenerator`, `EdgeTtsProvider`; chunks and batches from `config/tools.json` (`transcribe.chunkMaxMs`,
  `translate.batchLines` / `contextLines` / `style`, `readBack.clipsPerRequest`); the sound cut by `SceneAudio`
  (mono 16 kHz AAC 32 kbit/s) and the scenes by `SceneDetect` at the normal threshold.
- **Flows and steps** (`CostBench.Flow`):
  - **Subtitles** = Transcribe (whole video, `VideoTranscriber`'s chunks) + Translate with the Subtitles rules.
  - **Dubbing** = Transcribe (the same request — a Dubbing project transcribes its source once) + Translate with the
    Dubbing rules (a syllable budget a line) + one Edge voice request a line (free) + Read back all (every take,
    `readBack.clipsPerRequest` a request).
  - **Recap** = Find scenes (ffmpeg, free) + Transcribe picked scenes (`SceneAudioChunks`) + Write script + one Edge
    request a script block (free). Picks: every other scene from the first — the nearest a run without a person gets
    to the 5-min default target.
  - **Voice & Audio** spends no AI request with the default Edge voices; **Music Video**'s AI step is lyric timing
    on a song, not a 10-min source (the lyric-timing bench) — neither is a row here.
  - Not in a flow's default path, measured by their own benches: burned-in OCR (F2a: 42 requests / 60 852 tokens on
    570 s), Watch (P13-0b / C-7), Find speakers (P12 speaker bench).
- **Counted** (`CostMeter`): every answer a step's provider gives (repairs included) — requests, prompt (of it audio),
  output, thinking and cached tokens, the models that answered, the paid-tier price from `models.json` `prices`, and
  the step's wall time (Gemini requests paced at 10 a minute, Edge at `tts.edge.rpm`). Tokens = prompt + output +
  thinking. A request that could pass the cap (250 000, spec 300 000) is not sent.
- **Keys:** the owner's rule (2026-12-02) — text requests go through a fallback service only once every Gemini text
  model is at its usage limit (answers marked `fallback:`); sound requests stay on Gemini. The fallback
  service has since been removed.

## What the numbers decide

Nothing is switched by this run; it is the measured reference:

1. The per-flow numbers go in DECISIONS (D-204) and replace §4's Dubbing estimate.
2. **G-COST** (F6) compares against this run: "Dubbing 10 min tokens ≤ 30 % of now" uses this run's Dubbing total
   as "now"; "on-device language subtitles = transcription AI tokens 0" and "on-device OCR = requests 0" are checked
   step by step against the same table.
3. A step that costs far more than §4 expects (more than twice) gets a line in Open Questions before F3.

## Result (2026-12-03, D-204, G-COST in D-226)

Two runs reached the end on `key = primary`; every answer came from `gemini-3.5-flash-lite` (Flash and Flash Latest
were at their free-tier limit or busy, so the bench's fallback order reached Lite). Earlier dispatches stopped at
Transcribe: Lite writes a transcript's times as clock times without the colon
(`157.7` = 1:57.7 = 117.7 s) and labels scenes by matching those numbers against the prompt's seconds. The app now
reads an answer both ways and keeps the reading that drops fewer lines (`GeminiTranscribeProvider`, fixtures from run
[47222736301](https://github.com/Alalkipgen/Auto-Flow/actions/runs/47222736301)); after that, Subtitles and Dubbing
passed in run [47225233356](https://github.com/Alalkipgen/Auto-Flow/actions/runs/47225233356) and all three flows in
run [47229329481](https://github.com/Alalkipgen/Auto-Flow/actions/runs/47229329481).

| Flow, 10 min | Run 47225233356 | Run 47229329481 | §4 estimate (today) |
|---|---|---|---|
| Subtitles | 5 requests · 22 960 tokens · $0.0184 | 4 · 21 782 · $0.0172 | — |
| Dubbing | 14 · 34 565 · $0.0298 · 81 Edge lines | 9 · 28 385 · $0.0219 · 57 Edge lines | ≈ 60 · 75–85k |
| Recap | — (scene transcript refused, before the fix) | 2 · 17 097 · $0.0174 · 67 Edge blocks | — |

The two runs differ by how many lines Lite heard (81 vs 57 Dubbing lines); Transcribe is 52–63 % of Dubbing either
way. **"Now" for G-COST is the larger Dubbing run, 34 565 tokens / 14 requests** (the fuller transcript; the smaller
run gives the same verdict, D-226). No step costs more than twice §4's guess, so no Open Questions line (rule 3).

### Run 47229329481 — report unedited (headings one level down)

#### Cost bench — 2026-12-03

F2 (Phase 15). tears_of_steel_720p.mov (Tears of Steel, Blender Foundation, CC BY 3.0), the first 600 s, through each flow with the app's providers, prompts, chunks and batches. Tokens = prompt + output + thinking (49355 in all, cap 250000); cached = the part of the prompt read from Gemini's cache.

#### Steps

| Step | AI requests | Failed | Tokens | Prompt (audio) | Output | Thinking | Cached | Edge requests (free) | Time | USD (paid tier) |
|---|---|---|---|---|---|---|---|---|---|---|
| Transcribe (whole video) | 1 | 0 | 17909 | 15155 (0) | 2754 | 0 | 0 | 0 | 4 min 9 s | 0.0114 |
| Translate — Subtitles rules | 3 | 0 | 3873 | 1758 (0) | 2115 | 0 | 0 | 0 | 1 min 29 s | 0.0058 |
| Translate — Dubbing rules | 2 | 0 | 3718 | 2253 (0) | 1465 | 0 | 0 | 0 | 21 s | 0.0043 |
| Edge voice, every Dubbing line | 0 | 0 | 0 | 0 (0) | 0 | 0 | 0 | 57 | 2 min 14 s | 0.0000 |
| Read back all | 6 | 0 | 6758 | 4902 (3415) | 1856 | 0 | 0 | 0 | 2 min 22 s | 0.0061 |
| Find scenes (ffmpeg) | 0 | 0 | 0 | 0 (0) | 0 | 0 | 0 | 0 | 19 s | 0.0000 |
| Transcribe picked scenes | 1 | 0 | 11818 | 8591 (0) | 3227 | 0 | 0 | 0 | 16 s | 0.0106 |
| Write script | 1 | 0 | 5279 | 2920 (0) | 2359 | 0 | 0 | 0 | 2 min 12 s | 0.0068 |
| Edge voice, the script | 0 | 0 | 0 | 0 (0) | 0 | 0 | 0 | 67 | 3 min 9 s | 0.0000 |

#### Flows (per 10 min of source)

| Flow | AI requests | Failed | Tokens | Prompt (audio) | Output | Thinking | Cached | Edge requests (free) | Time | USD (paid tier) |
|---|---|---|---|---|---|---|---|---|---|---|
| **Subtitles** | 4 | 0 | 21782 | 16913 (0) | 4869 | 0 | 0 | 0 | 5 min 38 s | 0.0172 |
| **Dubbing** | 9 | 0 | 28385 | 22310 (3415) | 6075 | 0 | 0 | 57 | 9 min 7 s | 0.0219 |
| **Recap** | 2 | 0 | 17097 | 11511 (0) | 5586 | 0 | 0 | 67 | 5 min 55 s | 0.0174 |

Steps a flow runs: Subtitles = Transcribe (whole video) + Translate — Subtitles rules; Dubbing = Transcribe (whole video) + Translate — Dubbing rules + Edge voice, every Dubbing line + Read back all; Recap = Find scenes (ffmpeg) + Transcribe picked scenes + Write script + Edge voice, the script.
Voice & Audio (Edge voices) and Music Video spend no AI request here: Edge is free, Music Video's lyric timing is the lyric-timing bench.

Models that answered: {gemini-3.5-flash-lite=14}.

#### Notes

- Recap: 133 scenes found (threshold 10), 67 picked (289 s).

### Run 47225233356 — report unedited (headings one level down)

#### Cost bench — 2026-12-03

F2 (Phase 15). tears_of_steel_720p.mov (Tears of Steel, Blender Foundation, CC BY 3.0), the first 600 s, through each flow with the app's providers, prompts, chunks and batches. Tokens = prompt + output + thinking (44526 in all, cap 250000); cached = the part of the prompt read from Gemini's cache.

#### Steps

| Step | AI requests | Failed | Tokens | Prompt (audio) | Output | Thinking | Cached | Edge requests (free) | Time | USD (paid tier) |
|---|---|---|---|---|---|---|---|---|---|---|
| Transcribe (whole video) | 1 | 0 | 18602 | 15155 (0) | 3447 | 0 | 0 | 0 | 2 min 14 s | 0.0132 |
| Translate — Subtitles rules | 4 | 0 | 4358 | 2579 (0) | 1779 | 0 | 0 | 0 | 18 s | 0.0052 |
| Translate — Dubbing rules | 4 | 0 | 6599 | 3811 (0) | 2788 | 0 | 0 | 0 | 2 min 47 s | 0.0081 |
| Edge voice, every Dubbing line | 0 | 0 | 0 | 0 (0) | 0 | 0 | 0 | 81 | 4 min 1 s | 0.0000 |
| Read back all | 9 | 0 | 9364 | 6749 (4595) | 2615 | 0 | 0 | 0 | 1 min 24 s | 0.0086 |
| Find scenes (ffmpeg) | 0 | 0 | 0 | 0 (0) | 0 | 0 | 0 | 0 | 20 s | 0.0000 |
| Transcribe picked scenes | 0 | 1 | 0 | 0 (0) | 0 | 0 | 0 | 0 | 24 s | 0.0000 |
| Write script | 1 | 0 | 5603 | 2634 (0) | 2969 | 0 | 0 | 0 | 10 s | 0.0082 |
| Edge voice, the script | 0 | 0 | 0 | 0 (0) | 0 | 0 | 0 | 67 | 3 min 12 s | 0.0000 |

#### Flows (per 10 min of source)

| Flow | AI requests | Failed | Tokens | Prompt (audio) | Output | Thinking | Cached | Edge requests (free) | Time | USD (paid tier) |
|---|---|---|---|---|---|---|---|---|---|---|
| **Subtitles** | 5 | 0 | 22960 | 17734 (0) | 5226 | 0 | 0 | 0 | 2 min 32 s | 0.0184 |
| **Dubbing** | 14 | 0 | 34565 | 25715 (4595) | 8850 | 0 | 0 | 81 | 10 min 25 s | 0.0298 |
| **Recap** | 1 | 1 | 5603 | 2634 (0) | 2969 | 0 | 0 | 67 | 4 min 5 s | 0.0082 |

Steps a flow runs: Subtitles = Transcribe (whole video) + Translate — Subtitles rules; Dubbing = Transcribe (whole video) + Translate — Dubbing rules + Edge voice, every Dubbing line + Read back all; Recap = Find scenes (ffmpeg) + Transcribe picked scenes + Write script + Edge voice, the script.
Voice & Audio (Edge voices) and Music Video spend no AI request here: Edge is free, Music Video's lyric timing is the lyric-timing bench.

Models that answered: {gemini-3.5-flash-lite=19}.

#### Notes

- Recap: 133 scenes found (threshold 10), 67 picked (289 s).
- Transcribe scenes 0: no answer (Failed(code=invalid_scenes, msg=gemini-3.5-flash-lite did not give every scene's lines inside its time (asked twice))).
