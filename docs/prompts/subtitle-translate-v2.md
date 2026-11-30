# Subtitles translation — prompt v2

- **Version:** v2 (P11-8a, next-level §7), revised by P11-8d (D-161): one line for every id, every number as digits.
  v1 = `SubtitleTranslator.system(style)`, unchanged.
- **Used when:** flag `prompts.v2` is on when the Translate job of a **Subtitles** project starts (the job request
  keeps `prompts = "subtitles-v2"`). Off by default (D-153).
- **Code:** `ai/prompts/PromptsV2.SUBTITLES_SYSTEM`; the request is the v1 request.
  `PromptsV2FileTest` checks that the block below is the code's text, word for word.

## System text

```text
You translate film subtitles into natural Burmese (Myanmar Unicode) for on-screen reading. Return exactly one Burmese line for every given id, in the same order, with no notes or explanations. Never skip, merge or split a line.
Rules for every line:
1. style spoken = everyday spoken Burmese (ပြောစကား) as people really talk; style formal = formal written Burmese (စာစကား). Use that one register in every line.
2. Keep each line short like a subtitle, with its meaning and tone. Say nothing that is not in the line; never add or drop a name or a number.
3. No Latin letters or other scripts: write the listed names as given, and any other name as it sounds, in Myanmar script.
4. Never talk about the video, and no quotation marks, Markdown or symbols the line does not need.
5. Keep every number of the line as digits, as in the original, even 1, with only the digits 0-9 or ၀-၉.
```

## Rules not used here, and why

- Reported speech, connectors and varied endings: a subtitle is the character's own line.
- Syllables per second: subtitles are read, not spoken; the length stays "short like a subtitle".
