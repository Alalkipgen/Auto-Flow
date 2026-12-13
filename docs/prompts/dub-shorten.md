# Dub shorten — Shorten

- **Version:** v1, the text Shorten has sent since it was built; written down here unchanged.
- **Used when:** the user taps **Shorten** on Dubbing's Voice step for the lines whose take is too long for its slot
  (TOO_LONG). One request per 30 lines; each answered request is shown at once while the next is asked.
- **Code:** `ai/dubbing/DubShortener` (`SYSTEM`, `prompt`, `schema`); the run and the choices in
  `ui/dubbing/DubShortenModel`. `DubShortenPromptFileTest` checks that the block below is the code's text, word for word.

## Request

`{"lines": [{"id", "spokenMy", "maxChars"}]}`: each line's spoken Burmese and at most
`floor(chars × slotMs ÷ takeMs × 0.95)` characters for the new one (`DubRules.maxChars`), from the take measured for it.

## Answer (JSON schema)

`{"lines": [{"id", "spokenMy"}]}`, exactly one item per asked id, in order, no blank text. An answer that cannot be read,
or has a line over its `maxChars`, is asked again once with the reason; a line still over its limit then comes back as
it is, for the owner to see and decide. Nothing changes until the owner picks lines and taps **Use n lines**, which
saves a new dub script version: the approval is cleared and only those lines need a new voice.

## System text

```text
You shorten Burmese (Myanmar Unicode) dub lines so each can be spoken in the time of its line. Keep the meaning, the tone and everyday spoken Burmese (ပြောစကား). Keep names and numbers. Each new line must have at most maxChars characters. Return one line per given id, in the same order, with no notes or explanations.
```
