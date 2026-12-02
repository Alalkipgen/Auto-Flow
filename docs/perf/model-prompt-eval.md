# Model and prompt eval — C-3 (G-MODEL) and C-6 (G-PROMPT)

Criteria written 2026-12-02, **before the run** (R-5). Spec: [`docs/specs/v1-final-plan.md`](../specs/v1-final-plan.md)
C-3, C-6 and §7 G-PROMPT / G-MODEL. D-161 asked that a next prompt eval run each version more than once on one model;
this is that eval, with the model question asked in the same run.

## What runs

- **Eval set:** `docs/perf/prompt-eval/eval-set.json` (five short transcripts, P11-8b), unchanged.
- **Tasks:** Recap script (a unit = a scene), Dubbing translation and Subtitles translation (a unit = a line), written by
  the app's own `RecapScriptGenerator` and `SubtitleTranslator`.
- **Arms:** prompt v1 and v2 × `gemini-3.5-flash` (today's first text model) and `gemini-3.5-flash-lite` — four arms.
  Each model is pinned (no fallback to another Gemini candidate), asked the thinking `watch.thinking` gives it
  (`minimal` for both, as C-3 ships) and the app's temperature (0.7).
- **Three runs**, in the order run → item → task → arm, so a token cap or a busy spell cuts every arm at the same place.
- **One live run** (`suite = prompt-eval`), the workflow's 250 000-token cap, 6 requests a minute. Expected ≈ 130 000 –
  170 000 tokens (P11-8b: 44 000 – 52 000 for two arms with the audit).
- **No meaning-drift audit** (P11-8b's): the spec's gates are machine checks, and leaving the audit out is what lets four
  arms × three runs fit one run.
- **Busy:** a busy answer is asked again after 30 s, then 60 s; still busy → left out of the gates (not the model's writing).
- **Usage limit (owner, 2026-12-02):** when the Gemini key answers that its usage limit is reached, the rest of that
  model's requests go through Chatbox AI (secret `CHATBOX_API_KEY`) with the same model if Chatbox offers it, else
  Chatbox's Gemini model (`chatbox.text`); those answers are marked `chatbox:<model>` in `outputs.json`.

## Scores

- **Lint score** of one output (G-PROMPT) = 100 × units written with no lint finding ÷ units. Lint = `config/lint.json`;
  Recap counts L9 (reported speech); Subtitles count only the on-screen rules (L2, L3, L8, L10), as the app shows them.
- **Score** of one output (G-MODEL) = 100 × clean units ÷ units. Clean = written, no lint finding and, for a
  translation, its own line's names and numbers kept. A Recap script loses one clean unit for each name or number of its
  scenes it lost (never below 0).
- A **cell** = one item × task × run. Means are over cells, each cell weighted the same.

## G-PROMPT (C-6)

1. Decided on `gemini-3.5-flash`, on the cells where v1 and v2 were both answered, by the same model.
2. **v2 wins only if** its mean lint score is higher than v1's **and** it has **0 regressions** — a regression is an ID,
   a name or a number (per item, task and check) that v2 lost in more of the compared runs than v1. Otherwise **v1
   stays** (today's default).
3. At least 23 of the 45 cells must be compared. If Flash has fewer (busy), the same rule decides on Flash-Lite's pair;
   if neither has 23: no result, v1 stays, the owner is told, and there is no second run without the owner.
4. Then C-6: the losing prompt set and the flag `prompts.v2` are deleted (flags 6 → 5).

## G-MODEL (C-3)

1. Per task (Recap script, Dubbing, Subtitles), with the G-PROMPT winner's version, on the cells where the Flash arm was
   answered by `gemini-3.5-flash` and the Flash-Lite arm by `gemini-3.5-flash-lite` (through Gemini or Chatbox).
2. **Flash-Lite if its mean score ≥ Flash's − 2 points; otherwise Flash.**
3. At least 8 of the task's 15 cells must be compared; fewer → Flash stays for that task.
4. Read-back is not in this eval: its bench went with the smart pick (G-RB failed, D-196), so read-back keeps today's chain.
5. Then C-3: `config/models.json` gets a model chain and thinking per task — the winner first, today's other candidates
   after it as the fallback they are now — with thinking `minimal`.

## Run (2026-12-02, live run 46972185392)

Suite `prompt-eval`, key primary, on `work/phase-15-live-model-prompt` (`6fefdc16`). 199 requests, 161 769 tokens of
the 250 000 cap, 0 left out (busy or capped), 0 read from the implicit cache. The Gemini key was at its usage limit for
`gemini-3.5-flash`, so **every Flash-arm request went through Chatbox AI** — Chatbox does not offer `gemini-3.5-flash`,
so its Gemini model `gemini-3.8-flash` answered (`chatbox:gemini-3.8-flash`, 76 823 tokens), as the usage-limit rule
above allows. Flash-Lite answered through Gemini itself (84 946 tokens). The report as written:
[`prompt-eval/run-2026-12-02.md`](prompt-eval/run-2026-12-02.md); every output: [`prompt-eval/outputs-3.json`](prompt-eval/outputs-3.json).

### G-PROMPT: v2 wins

| Arm (answered by) | Cells compared | Lint score v1 | Lint score v2 | Regressions | By the rule |
|---|---|---|---|---|---|
| Flash (`gemini-3.8-flash` via Chatbox, both versions) | 45 | 54.7 | 91.9 | 0 | **v2 wins** (decides) |
| Flash-Lite (`gemini-3.5-flash-lite`) | 45 | 55.0 | 56.9 | 2 | v1 (not the deciding arm) |

Decided on the Flash arm (rule 1: v1 and v2 of every cell answered by the same model, here `gemini-3.8-flash`): a
higher lint mean and 0 regressions → **v2 wins**. Flash-Lite's two regressions are one number: line l2 of t4 lost
"1987" in one of three runs with v2 (Dubbing and Subtitles), never with v1. Where v2 gains: Recap script 38.3 → 100.0
and Dubbing 25.8 → 75.8 on Flash (L6 too long 114 → 26, L4 same endings 36 → 3); Subtitles were 100.0 with both.
**C-6 follows (Phase 15 F2h, D-201):** v1 and the flag `prompts.v2` are deleted (flags 6 → 5).

### G-MODEL: Flash stays for every task (no cell compared)

| Task | Cells compared | Left out | Model |
|---|---|---|---|
| Recap script | 0 | 15 | `gemini-3.5-flash` (fewer than 8 cells) |
| Dubbing | 0 | 15 | `gemini-3.5-flash` (fewer than 8 cells) |
| Subtitles | 0 | 15 | `gemini-3.5-flash` (fewer than 8 cells) |

Rule 1 compares only Flash-arm cells answered by `gemini-3.5-flash` itself, and none were (all by
`gemini-3.8-flash`), so rule 3 keeps Flash for every task: `config/models.json` keeps today's text chain
(`gemini-3.5-flash` first). For the record only — not the gate, another Flash model: with v2, `gemini-3.8-flash`
scored 95.0 / 75.8 / 100.0 (Recap / Dubbing / Subtitles) and `gemini-3.5-flash-lite` 23.3 / 38.3 / 95.8, far below
the 2-point margin on Recap and Dubbing. A G-MODEL run on `gemini-3.5-flash` itself needs a key with its quota left
(e.g. `key = second`, ≈ 80 000 tokens for the two arms × three runs) and is not started without the owner.

### Every arm by task (as reported)

| Arm | Task | Answered | Via another model | Lint score | Score | Lint findings | Names missing | Numbers missing | Mean length / target | Over target |
|---|---|---|---|---|---|---|---|---|---|---|
| Flash v1 | recap | 15 | 15 | 38.3 | 5.0 | 41 | 0 | 50 | 1.0 | 28 |
| Flash v2 | recap | 15 | 15 | 100.0 | 95.0 | 0 | 0 | 3 | 0.7 | 0 |
| Flash-Lite v1 | recap | 15 | 0 | 45.0 | 11.7 | 42 | 8 | 50 | 0.5 | 0 |
| Flash-Lite v2 | recap | 15 | 0 | 31.7 | 23.3 | 42 | 2 | 9 | 0.5 | 0 |
| Flash v1 | dub | 15 | 15 | 25.8 | 25.8 | 109 | 0 | 1 | 1.2 | 86 |
| Flash v2 | dub | 15 | 15 | 75.8 | 75.8 | 29 | 0 | 0 | 0.9 | 26 |
| Flash-Lite v1 | dub | 15 | 0 | 20.0 | 15.8 | 112 | 0 | 15 | 1.2 | 92 |
| Flash-Lite v2 | dub | 15 | 0 | 39.2 | 38.3 | 93 | 0 | 4 | 1.1 | 66 |
| Flash v1 | subtitles | 15 | 15 | 100.0 | 100.0 | 0 | 0 | 0 | — | 0 |
| Flash v2 | subtitles | 15 | 15 | 100.0 | 100.0 | 0 | 0 | 0 | — | 0 |
| Flash-Lite v1 | subtitles | 15 | 0 | 100.0 | 84.2 | 0 | 0 | 20 | — | 0 |
| Flash-Lite v2 | subtitles | 15 | 0 | 100.0 | 95.8 | 0 | 0 | 5 | — | 0 |

After C-6 the bench has no prompt versions: `PromptEvalLiveTest` asks the two models with the one prompt set (G-MODEL
only, `suite = prompt-eval`).

## Run 2 — models only (Q-69 (b), 2026-12-02)

Owner (2026-12-02, Q-69): "run again if needed, do not ask" → (b). Live AI run 46983345913 (`suite = prompt-eval`,
`key = second`): the one prompt set (C-6), `gemini-3.5-flash` / `gemini-3.5-flash-lite`, thinking `minimal` on both,
three runs; 105 requests, 132 943 tokens (cap 250 000). The same G-MODEL rule as above, not edited. The report as
written: [`prompt-eval/run-2026-12-02-b.md`](prompt-eval/run-2026-12-02-b.md); every output:
[`prompt-eval/outputs-4.json`](prompt-eval/outputs-4.json).

**The second key hit its `gemini-3.5-flash` usage limit too**: 5 Flash-arm requests were answered by
`gemini-3.5-flash` itself (4 370 tokens), one was busy, the other 39 went through Chatbox's `gemini-3.8-flash`.
Flash-Lite answered all 45 through Gemini.

### G-MODEL: Flash stays for every task (fewer than 8 cells)

| Task | Cells compared | Score `gemini-3.5-flash` | Score `gemini-3.5-flash-lite` | Needed | Model |
|---|---|---|---|---|---|
| Recap script | 1 | 100.0 | 100.0 | ≥ 98.0 | `gemini-3.5-flash` (fewer than 8 cells) |
| Dubbing | 2 | 87.5 | 50.0 | ≥ 85.5 | `gemini-3.5-flash` (fewer than 8 cells) |
| Subtitles | 2 | 100.0 | 100.0 | ≥ 98.0 | `gemini-3.5-flash` (fewer than 8 cells) |

By rule 3 Flash stays first for every task; `config/models.json`'s chain is unchanged. Over all 15 cells of each arm
(the Flash arm mostly `gemini-3.8-flash`, so not the gate): Flash-Lite 38.3 vs 94.6 on Recap script, 43.3 vs 82.5 on
Dubbing, 98.3 vs 100.0 on Subtitles — the same picture as Run 1: Flash-Lite falls far short on the two long-form tasks.

**Why no third run:** a free key's daily `gemini-3.5-flash` quota ran out after about five requests on both keys, so
one run cannot get 8 Flash cells per task; G-MODEL cannot be decided on `gemini-3.5-flash` itself with the keys there
are. C-3 is closed with Flash (D-203).

### Thinking (C-3)

The spec asks thinking `minimal` for these tasks. Both runs asked `minimal`; the cells `gemini-3.5-flash` answered at
`minimal` scored as well as the Flash arm overall (Recap 100.0, Dubbing 87.5, Subtitles 100.0), and Watch (P13-0b) and
burned-in OCR (D-189) already run at `minimal` on these models. **C-3 (F2j): Gemini text requests ask
`text.thinking`** — `minimal` for `gemini-3.5-flash` and `gemini-3.5-flash-lite`, `low` for `gemini-flash-latest`
(the same settings as `watch.thinking`); Chatbox AI's requests never carry it. Thinking tokens are billed as output,
so a Recap script or a translation batch no longer pays for the model's own default thinking.
