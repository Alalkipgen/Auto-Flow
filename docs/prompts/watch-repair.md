# Beat repair without the video — prompt v1

- **Version:** v1 (P13-0b T2, next-level §6.7 / §6.9, D-180). Sent only while `config/models.json`
  `watch.levers.repairByKind` is on (off by default: every repair sends the window's video again, as prompt v1 of
  [`watch-ledger.md`](watch-ledger.md) says); the watch bench turns it on.
- **When:** a repair round in which every beat still invalid can be fixed from its own fields
  (`BeatRules.Problem.needsVideo` false — today only an importance outside 1–5). A round with any problem that needs the
  picture or sound (outside the part, too short or long, no visual, a DIALOGUE beat without its words, the wrong
  shape) sends the window's video again with the §6.7 note, for all the beats still invalid. Fixes that do not change
  the meaning are made in code and need no request: a bare list instead of `{"beats":[…]}`, start and end swapped,
  times written as text (`1:42`, `102s`). At most two repair rounds (`IdRepair.MAX_ROUNDS`); a beat still invalid is
  left out and reported, never guessed.
- **Request:** text only, no `fileData` and no media resolution, with the thinking setting of the model (T1). The text:
  the rules below, the part's times (seconds and m:ss), the window's beats **in full** as one JSON object per line (as
  last answered, times in seconds of the whole film), then the problems (`beat n: …`).
- **Answer:** the schema of prompt v1 (`WatchLedgerPrompt.SCHEMA`), only the beats named; checked by the same rules.
  Its times are taken as film time (they were sent so).
- **Code:** `ai/watch/WatchRepairPrompt.INSTRUCTIONS`; `WatchRepairPromptFileTest` checks that the block below is the
  code's text, word for word.

## Rules text

```text
Below are the story beats you listed for one part of a film, and the problems found in some of them. The video is not sent again: fix those beats from what they already say.
Rules:
1. Answer only the beats named in the problems, with their n, in the same JSON shape as before.
2. Change only what a problem names; keep every other field exactly as it is.
3. importance: 1 (background) to 5 (a turning point of the story).
4. start and end stay seconds from the start of the whole film.
5. If a beat cannot be fixed from what it already says, leave it out of the answer.
```

## Why

- A repair that needs no new picture or sound should not pay for the window's frames and sound again (≈ 5 000 tokens
  at 1 fps LOW); a text request costs the beats' text.
- The whole window's beats are sent so the model rates importance against the rest of the part, not alone.
- Rule 5 keeps the §6.7 rule: what cannot be fixed is left out and reported, not invented.
