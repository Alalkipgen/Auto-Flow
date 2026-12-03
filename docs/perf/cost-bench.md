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

## Run (live run 47063015329, 2026-12-03, `key = primary`)

The first try (live run 46989726182, 2026-12-02) came back with 1 request answered: the key was at its daily
`gemini-3.5-flash` limit, and `gemini-3.5-flash-lite` did not give every scene's lines inside its time for Transcribe
(asked twice), so nothing downstream ran. It was started again after the daily reset; that run is the reference below
(unchanged; also in [`cost-bench/run-47063015329.md`](cost-bench/run-47063015329.md)).

### What it decided

- **Dubbing 10 min = 34 370 tokens / 14 AI requests** (+ 82 free Edge requests) — "now" for G-COST (F6): the target is
  ≤ 30 % = **≤ 10 311 tokens**. §4's estimate (≈ 75–85k / ≈ 60) was more than twice the measured cost: Transcribe sends the
  600 s in one request (`transcribe.chunkMaxMs`), Dubbing translate 4 requests, Read back all 9 (10 takes a request).
- **Subtitles 10 min = 24 181 tokens / 6 requests; Recap = 5 297 tokens / 1 request measured** — Recap's Transcribe
  picked scenes was not measured: `gemini-3.5-flash-lite` failed it (67 scenes, 289 s in one request, asked twice) in
  both runs. By the cost model (`CostEstimate.transcribe`: 289 s × 44 + 300) it would add ≈ 13 000 tokens / 1 request.
  Q-71 asks what to do about Lite failing scene transcription.
- **No step costs more than twice §4's figure** — Transcribe 18 319 tokens / 1 request (§4: ≈ 35k / 30), Read back all
  9 855 / 9 (§4: ≈ 20–35k) — so no Open Question for cost before F3.
- What G-COST's other lines remove from this table: on-device subtitles = Transcribe's 18 319 tokens (both Subtitles and
  Dubbing); on-device OCR is not in a default flow (F2a's 42 requests / 60 852 tokens on 570 s is its "now").
- Read with care: 17 of the 20 answers came from `gemini-3.5-flash-lite` (the key reached its Flash limit after 3), so
  output lengths are Lite's; the prompt side does not depend on the model. Transcribe's answer carried no per-modality
  count, so its audio column reads 0 (its prompt is ≈ 25 tokens a second of sound). No thinking tokens were billed
  (`text.thinking` `minimal`, D-203), and no prompt was read from Gemini's implicit cache (0 cached in every step).
  Translate — Subtitles took 11 min 50 s for 5 requests (busy answers asked again); the other steps ran at their pace.

### Cost bench — 2026-12-03

F2 (Phase 15). tears_of_steel_720p.mov (Tears of Steel, Blender Foundation, CC BY 3.0), the first 600 s, through each flow with the app's providers, prompts, chunks and batches. Tokens = prompt + output + thinking (45529 in all, cap 250000); cached = the part of the prompt read from Gemini's cache.

#### Steps

| Step | AI requests | Failed | Tokens | Prompt (audio) | Output | Thinking | Cached | Edge requests (free) | Time | USD (paid tier) |
|---|---|---|---|---|---|---|---|---|---|---|
| Transcribe (whole video) | 1 | 0 | 18319 | 15128 (0) | 3191 | 0 | 0 | 0 | 37 s | 0.0125 |
| Translate — Subtitles rules | 5 | 0 | 5862 | 3181 (0) | 2681 | 0 | 0 | 0 | 11 min 50 s | 0.0077 |
| Translate — Dubbing rules | 4 | 0 | 6196 | 4141 (0) | 2055 | 0 | 0 | 0 | 2 min 33 s | 0.0104 |
| Edge voice, every Dubbing line | 0 | 0 | 0 | 0 (0) | 0 | 0 | 0 | 82 | 4 min 2 s | 0.0000 |
| Read back all | 9 | 0 | 9855 | 7139 (4966) | 2716 | 0 | 0 | 0 | 3 min 10 s | 0.0089 |
| Find scenes (ffmpeg) | 0 | 0 | 0 | 0 (0) | 0 | 0 | 0 | 0 | 15 s | 0.0000 |
| Transcribe picked scenes | 0 | 1 | 0 | 0 (0) | 0 | 0 | 0 | 0 | 2 min 16 s | 0.0000 |
| Write script | 1 | 0 | 5297 | 2634 (0) | 2663 | 0 | 0 | 0 | 20 s | 0.0074 |
| Edge voice, the script | 0 | 0 | 0 | 0 (0) | 0 | 0 | 0 | 67 | 3 min 8 s | 0.0000 |

#### Flows (per 10 min of source)

| Flow | AI requests | Failed | Tokens | Prompt (audio) | Output | Thinking | Cached | Edge requests (free) | Time | USD (paid tier) |
|---|---|---|---|---|---|---|---|---|---|---|
| **Subtitles** | 6 | 0 | 24181 | 18309 (0) | 5872 | 0 | 0 | 0 | 12 min 27 s | 0.0202 |
| **Dubbing** | 14 | 0 | 34370 | 26408 (4966) | 7962 | 0 | 0 | 82 | 10 min 22 s | 0.0319 |
| **Recap** | 1 | 1 | 5297 | 2634 (0) | 2663 | 0 | 0 | 67 | 5 min 59 s | 0.0074 |

Steps a flow runs: Subtitles = Transcribe (whole video) + Translate — Subtitles rules; Dubbing = Transcribe (whole video) + Translate — Dubbing rules + Edge voice, every Dubbing line + Read back all; Recap = Find scenes (ffmpeg) + Transcribe picked scenes + Write script + Edge voice, the script.
Voice & Audio (Edge voices) and Music Video spend no AI request here: Edge is free, Music Video's lyric timing is the lyric-timing bench.

Models that answered: {gemini-3.5-flash-lite=17, gemini-3.5-flash=3}.

#### Notes

- Recap: 133 scenes found (threshold 10), 67 picked (289 s).
- Transcribe scenes 0: no answer (Failed(code=invalid_scenes, msg=gemini-3.5-flash-lite did not give every scene's lines inside its time (asked twice))).
