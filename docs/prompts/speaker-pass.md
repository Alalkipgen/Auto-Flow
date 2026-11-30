# Speaker pass — prompt v1

- **Version:** v1 (P12-0, next-level §8, D-162). Benched by P12-0 (`docs/perf/speaker-bench.md`); the Dubbing job
  (P12-2) sends the same request.
- **Request:** one chunk of the source sound (lines spanning ≤ 60 s, plus 0.3 s each side, 16 kHz mono WAV, inline), then this
  text: the rules below, a language hint, the **known speakers** (id, gender, age group, the name only when the user
  confirmed it, the voice description an earlier chunk gave), the chunk's **lines** (`n. start–end s: words`, seconds in
  the chunk's audio) and, in a repair round, the note of §6.7.
- **Answer:** `{"speakers":[{"id","gender","age","voice"}],"lines":[{"n","speaker"}]}` with a JSON schema; a speaker
  is a listed id or `unsure`. Checked in code (`ai/speakers/SpeakerPass`): every line once, its speaker listed; repair
  asks only the invalid lines (≤ 2 rounds); the rest stays unresolved. A confirmed speaker is never changed. All
  answers are suggestions (R7).
- **Code:** `ai/speakers/SpeakerPrompt.INSTRUCTIONS`; `SpeakerPromptFileTest` checks that the block below is the
  code's text, word for word.

## Rules text

```text
The audio is a part of a film or video. Below are its spoken lines, numbered, each with the seconds from the start of this audio when it is said and its words. Say who speaks each line.
Rules:
1. Tell the speakers apart by their voices. The words and the order of the lines are only hints; one person often says several lines in a row.
2. Use the ids under "Known speakers" for people who were heard before; their descriptions say how they sound. Give a new id (the next free S number) only to a voice that is none of them.
3. For every speaker you use, give the gender (MALE, FEMALE or UNKNOWN), the age group (CHILD, ADULT, ELDER or UNKNOWN) and a short English description of the voice (pitch, tone, accent) that helps to recognise it later.
4. When you cannot tell who says a line (too short, overlapping or noisy), answer "unsure" for it instead of guessing.
5. Answer every line number exactly once.
```

## Why

- Voices, not words: dubbing needs one voice per person, and a line's words rarely say who speaks.
- Short voice descriptions carry a speaker from one chunk to the next without sending earlier audio again.
- `unsure` instead of a guess: an unsure line is shown for the user to pick (P12-3), a wrong guess is not.
