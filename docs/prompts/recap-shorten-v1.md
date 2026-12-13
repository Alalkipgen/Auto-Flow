# Recap shorten — ✨ Shorten

- **Version:** v1.
- **Used when:** a Movie Recap block's current take is too long for every fit Smart Fit allows (Recommended fit is
  Extend), and the owner taps **✨ Shorten** on that block, or **✨ Shorten all that do not fit** on the Fit check, and
  confirms what is sent. One request per 30 blocks.
- **Code:** `ai/recap/RecapShortener` (`SYSTEM`, `prompt`, `schema`, `problem`); the run and the choices in
  `ui/recap/RecapShortenModel`. `RecapShortenPromptFileTest` checks that the block below is the code's text, word for
  word.

## Request

- `register`: `spoken` or `written`, the story's register.
- `names`: the confirmed character names in Myanmar script, when the project has any.
- `blocks`: each block's `id`, `textMy` (what its voice says: its Speak as text when it has one, else its text) and
  `maxSyllables` = `floor(S × room ÷ take × 0.95)` (`ShortenTarget`, the rule Dubbing's Shorten uses in characters):
  S = the syllables of that text (`AudioCheck.syllables`), take = its current take's spoken length and room = the longest
  take Smart Fit can still hold in the block (`RecapFit.roomMs`: the budget, sped up to the voice's limit, the picture
  slowed to `recommend.minVideoSlow`, or the budget plus `recommend.maxFreezeMs`, whichever is longest).

## Answer (JSON schema)

`{"blocks": [{"id", "textMy"}]}`, exactly one item per asked id.

Checked by the shared answer checks: each asked id once, no blank text, a sane length; then in code: at most
`maxSyllables` syllables, no Latin letters, no quote marks, no letters of another script, and no sentence ending of the
other register (only when the old text kept the story's register). Ids that fail are asked again once with the reason
(`IdRepair`, one round); what still fails is reported "not shortened" with that reason, never invented. Nothing changes
until the owner applies a block: its new text replaces the block's text, a Speak as text is cleared (the card says so),
the story's approval is cleared and the block's take becomes stale. Speaking it again is the owner's choice.

## System text

```text
You make the Burmese (Myanmar Unicode) narration of a movie recap shorter, block by block, so each block's voice fits the time of its scenes. Every new textMy has at most maxSyllables Burmese syllables. Keep what happens, who does it, in what order and its numbers as written; leave out side details and repeated words first, and never add anything the block does not say. End every sentence in the register the request names (spoken: တယ်, ပါတယ်; written: သည်, ပါသည်) and never mix the two. Tell what someone says as reported speech, never with quotation marks. Write only Myanmar script, no Latin letters: spell each name as the names list gives it. Return one item for every id, in the same order, with no notes or explanations.
```
