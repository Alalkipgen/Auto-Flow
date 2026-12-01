# Beat ledger — prompt v1

- **Version:** v1 (P13-0, next-level §6.9, D-173). Benched by P13-0 (`docs/perf/watch-bench.md`); the ledger job
  (P13-3a) sends the same request.
- **Request:** the window of the uploaded proxy (D-171 / D-172) as `fileData` with `videoMetadata` (`startOffset`,
  `endOffset`, `fps` = the proxy's 1 fps) at `generationConfig.mediaResolution` = `MEDIA_RESOLUTION_LOW`
  (`config/models.json` `watch`); windows of 55 s, the next starting 5 s before the last ends. Then this text: the
  rules below, the window's times (seconds and m:ss), the **cast** (id + how to recognise them; a name only when the
  user confirmed it, R7), the last three **earlier beats** near the window's start (so the overlap is not listed twice)
  and, in a repair round, the note of §6.7.
- **Answer:** `{"beats":[{"n","start","end","type","visualMy","dialogue","castIds","importance"}]}` with a JSON schema;
  `start` / `end` in seconds of the whole film. Checked in code (`ai/watch/BeatLedgerPass`, `core/watch/BeatRules`):
  inside the window (1 s of slack at 1 fps), 1–20 s, importance 1–5, `visualMy` not empty, a DIALOGUE beat has its
  words, cast ids only from the list. Repair asks only the invalid beats (≤ 2 rounds); the rest is left out and
  reported. An answer whose times all count from the window's start is moved once. The same moment twice (same type,
  > 50 % overlap) is kept once; the ledger is numbered B001… in time order.
- **Code:** `ai/watch/WatchLedgerPrompt.INSTRUCTIONS`; `WatchLedgerPromptFileTest` checks that the block below is the
  code's text, word for word.

## Rules text

```text
The video above is one part of a film, with its sound. List the story beats in this part: the moments someone retelling the film would mention.
Rules:
1. A beat is 1 to 20 seconds long and lies inside this part. start and end are seconds from the start of the whole film, not from the start of this part (the part's times are given below).
2. type: DIALOGUE when what is said carries the moment, VISUAL when the picture carries it and nobody speaks, MIXED when both matter.
3. visualMy: one short sentence in Burmese (Myanmar script) saying what is seen: who does what, where. For a person on the cast list use the description given; otherwise describe them (a woman in a red coat). Never invent names.
4. dialogue: the words spoken in the beat, word for word, in the language spoken; empty when nobody speaks.
5. castIds: the ids from the cast list of the people in the beat; empty when none are listed.
6. importance: 1 (background) to 5 (a turning point of the story).
7. Number the beats n = 1, 2, 3… in time order. Skip black screens, titles and credits. Do not list again a beat from the earlier beats below.
```

## Why

- Film time, not window time: the ledger, the script's `beatIds` and the clip matcher (P13-5) all work on one timeline.
  The code still moves an answer that counted from the window's start, because `videoMetadata` clips the video.
- Burmese for what is seen (the user reads and edits the ledger, R3) but the words said stay verbatim in their own
  language: the script writer translates with the context, and a translated quote cannot be checked against the sound.
- Short beats (≤ 20 s) give the matcher (§6.9) ranges it can fit to a sentence; the importance lets the story summary
  (P13-4) and the Shorts finder (N-12) pick.
- Earlier beats instead of the whole ledger: the overlap is 5 s, so three beats are enough to stop a repeat, and the
  prompt stays small.
