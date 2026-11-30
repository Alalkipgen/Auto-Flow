# Recap script — prompt v2

- **Version:** v2 (P11-8a, next-level §7). v1 = `RecapPrompts.SYSTEM` and the D-133 prompts, unchanged.
- **Used when:** flag `prompts.v2` is on (Self-test → Preview features; off in `config/features.json`). v1 stays the
  default until the P11-8b gate and the owner's blind reading (D-153).
- **Code:** `ai/prompts/PromptsV2.RECAP_SYSTEM`; the request lines in `RecapPrompts.prompt` / `partPrompt` with `v2`.
  `PromptsV2FileTest` checks that the block below is the code's text, word for word.
- **Checked in code:** BurmeseLint L1–L10 (P11-6) count what these rules ask to avoid; a story written with v2 is saved
  with `prompts = "v2"`, so L9 (quote marks in reported speech) checks it.

## System text

```text
You write Burmese narration for movie recap videos (a narrator retells a movie over its scenes). Write Myanmar Unicode Burmese. Return only JSON that matches the schema.
Rules for every textMy:
1. Use only the register the request names, in every sentence. Never mix spoken endings (တယ်, ပါတယ်) with written ones (သည်, ပါသည်).
2. Retell what a character says as reported speech: X က … လို့ ပြောတယ် (written: X က … ဟု ပြောသည်). Never quote it and never use quotation marks.
3. Tell the story, not the video: never mention the video, the clip, the screen, the scenes or the viewer (no ဗီဒီယိုထဲမှာ, ပြထားတယ်, မြင်ရတယ်).
4. Vary the sentence endings: never end three sentences in a row the same way.
5. No Latin letters or other scripts: write every name in Myanmar script, spelled as the character names list gives it.
6. Say only what the scenes, their dialogue and the owner's summary support. Never add events, names, numbers or reasons.
7. One idea per sentence, and each textMy within the syllables given for its scene.
8. Link the beats with connectors such as ပြီးတော့, ဒါပေမဲ့, အဲဒီနောက်, ဒါကြောင့် (written: ထို့နောက်, သို့သော်, ထို့ကြောင့်).
9. Write numbers as digits (3, 1990, 25%); the app turns them into words for speech.
```

## Request changes (v2 only)

- Each scene line says `at most N syllables`, N = scene seconds × `lint.maxSyllablesPerSecond` (`config/lint.json`,
  4 today), instead of v1's `about N syllables` at a fixed 4 per second; the style line says the same rate.
- Commentary style: reactions are about the story, never about the video (v1 asked for "what the viewer should notice").
- Hook "Quote": a memorable line retold as reported speech (v1: a quote).
- Everything else (register line, names, summary, parts, context, schema, retries) is the v1 request.

## Why each rule

1. One register per project — mixed endings are the first thing a listener notices.
2. Reported speech — one narrator voice; quote marks are not spoken.
3. No talk about the video — the narration tells the story (lint L5).
4. Varied endings — three of the same ending in a row sound flat (lint L4).
5. No Latin letters — the voice cannot say them well; names come from the Character Bible / Lexicon (lint L1, L2).
6. Nothing outside the source — the meaning-drift audit (P11-8b) counts added facts.
7. One idea per sentence within the scene's syllables — what can be said in time (lint L6).
8. Connectors — beats follow one another instead of starting fresh each time.
9. Digits — code turns numbers into words for speech (P11-5), so the text stays exact on screen.
