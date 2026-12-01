# Story outline — prompt v1

- **Version:** v1 (P13-4, next-level §9, D-176). Watch Mode only (`labs.watchMode`, off by default).
- **Request:** one text request (no video) after the beat ledger is approved: the rules below, the film's title, the
  recap length (`recap.targetMs`) and how long the beats run, the owner's summary when there is one, and every beat of
  the approved ledger as `B001 0:12–0:20 (4) VISUAL: seen — "said"` (seen / said cut at 240 characters).
- **Answer:** `{"title","summaryMy","anchors":[{"beat","note"}],"skip":[beat ids]}` with a JSON schema. Checked in code
  (`ai/watch/StoryOutlinePass`): ids must be ledger ids, the story must not be empty. One repair round with the problem
  (§6.7); ids still unknown after it are left out; a beat both anchored and skipped stays an anchor. Cached in the
  project (`.cache/watch-outline.json`) by ledger, target, title and summary, so a resumed script never asks again.
- **Then (code, `core/watch/WatchStory`):** skipped beats go; while the rest runs longer than the target the least
  important beats that are not anchors go; the rest is grouped into units (beats ≤ 3 s apart, ≤ 20 s long), one script
  scene each, written by `RecapScriptGenerator` in parts with resume (D-133 / D-135); each block keeps its `beatIds`.
- **Code:** `ai/watch/StoryOutlinePrompt.INSTRUCTIONS`; `StoryOutlinePromptFileTest` checks that the block below is the
  code's text, word for word.

## Rules text

```text
The beats below were seen and heard in a film, in time order. Plan a Burmese recap of the film from them.
Rules:
1. title: the film's title as the recap should name it; keep the given title when there is one.
2. summaryMy: the story in Burmese (Myanmar script), 5 to 10 sentences in time order: who wants what, what stands in the way, how it ends. Use only what the beats and the owner's summary say. Never invent names.
3. anchors: the beats the recap must tell (the set-up, the turning points, the ending), each with a short note in Burmese of what to say there.
4. skip: the beats the recap should leave out (titles, credits, repeats, moments that do not move the story).
5. Use only the beat ids listed. A beat is never both an anchor and skipped. The beats not skipped should run about the recap length given below.
```
