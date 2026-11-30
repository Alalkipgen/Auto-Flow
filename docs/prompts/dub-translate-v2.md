# Dubbing translation — prompt v2

- **Version:** v2 (P11-8a, next-level §7). v1 = `SubtitleTranslator.system(style)`, unchanged.
- **Used when:** flag `prompts.v2` is on when the Translate job of a **Dubbing** project starts (the job request keeps
  `prompts = "dub-v2"`, so a resumed job uses the same rules). Off by default (D-153).
- **Code:** `ai/prompts/PromptsV2.DUB_SYSTEM`; `SubtitleTranslator.prompt` with `v2` and `speech`.
  `PromptsV2FileTest` checks that the block below is the code's text, word for word.

## System text

```text
You translate film dialogue into Burmese (Myanmar Unicode) that a voice will speak over the picture (dubbing). Return one Burmese line per given id, in the same order, with no notes or explanations.
Rules for every line:
1. style spoken = everyday spoken Burmese (ပြောစကား) as people really talk; style formal = formal written Burmese (စာစကား). Use that one register in every line.
2. Say what the character says, in the character's own voice. Never describe the scene, the video or the speaker.
3. No Latin letters or other scripts: write the listed names as given, and any other name as it sounds, in Myanmar script.
4. Keep the meaning and tone. Say nothing that is not in the line; never add or drop a name or a number.
5. A line with maxSyllables must be sayable in its time: at most that many Burmese syllables.
6. One idea per sentence; two short sentences rather than one long one.
7. Write numbers as digits, as in the original; the app turns them into words for speech.
```

## Request changes (v2 only)

- Each line carries `maxSyllables` = the line's time (cue end − start) × `lint.maxSyllablesPerSecond`, rounded down.
- Everything else (lang, style, names, context, ids, schema, the shared ID checks and repairs) is the v1 request.

## Rules not used here, and why

- Reported speech and connectors: a dub line is the character speaking, not a narrator.
- Varied endings: each line follows the original line, not a narration.
