# Cost bench — 10-min reference per flow (Phase 15 F2)

Spec ([v1-final-plan](../specs/v1-final-plan.md) §4, §6 F2): "a cost bench on a 10-min reference per flow — tokens,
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
- **Keys:** the owner's rule (2026-12-02) — text requests go through Chatbox AI only once every Gemini text model is
  at its usage limit (answers marked `chatbox:`); sound requests stay on Gemini.

## What the numbers decide

Nothing is switched by this run; it is the measured reference:

1. The per-flow numbers go in DECISIONS (D-204) and replace §4's Dubbing estimate.
2. **G-COST** (F6) compares against this run: "Dubbing 10 min tokens ≤ 30 % of now" uses this run's Dubbing total
   as "now"; "on-device language subtitles = transcription AI tokens 0" and "on-device OCR = requests 0" are checked
   step by step against the same table.
3. A step that costs far more than §4 expects (more than twice) gets a line in Open Questions before F3.
