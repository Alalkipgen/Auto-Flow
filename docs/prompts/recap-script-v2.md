# Recap script — prompt v2

- **Version:** v2, the only Recap script prompt; a story written with it is saved with `prompts = "v2"`.
- **Used when:** ✨ Write script runs (one request, or every part of a long recap).
- **Code:** `ai/prompts/PromptsV2.RECAP_SYSTEM`; the request lines in `RecapPrompts.prompt` / `partPrompt`.
  `PromptsV2FileTest` checks that the block below is the code's text, word for word.
- **Checked in code:** Burmese lint counts what these rules ask to avoid; its Quote rule (quote marks in reported
  speech) checks stories saved with `prompts = "v2"`.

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

## Request

- Each scene line says `at most N syllables`, N = the scene's budget in seconds (`RecapFit.budgetMs`: the scene
  less the voice's lead and the pause after it, 0.4 s) × the rate, what lint's Too long and the fit chip count
  too; the style line says the same rate. The rate is the recap's locked voice's Voice pace once that voice is
  measured (rounded to 0.1, within 3–5, fixed for the whole run and saved as the story's `rate`), else
  `lint.maxSyllablesPerSecond` (`config/lint.json`, 4 today). The system prompt is the same at every rate.
- Commentary style: reactions are about the story, never about the video.
- Hook "Quote": a memorable line retold as reported speech.
- Register line, names, summary, parts, context, schema and retries as described in
  [specs/movie-recap.md](../specs/movie-recap.md#story).

## Why each rule

1. One register per project — mixed endings are the first thing a listener notices.
2. Reported speech — one narrator voice; quote marks are not spoken.
3. No talk about the video — the narration tells the story (lint: Meta talk).
4. Varied endings — three of the same ending in a row sound flat (lint: Same ending).
5. No Latin letters — the voice cannot say them well; names come from the characters and Pronunciation (lint: Latin,
   Other script).
6. Nothing outside the source — the meaning-drift check of the prompt eval counts added facts.
7. One idea per sentence within the scene's syllables — what can be said in time (lint: Too long).
8. Connectors — beats follow one another instead of starting fresh each time.
9. Digits — code can turn numbers into words for speech (Numbers as words), so the text stays exact on screen.
