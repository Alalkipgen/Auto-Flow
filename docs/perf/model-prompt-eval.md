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

## Run

Not run yet.
