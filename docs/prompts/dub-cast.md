# Dubbing translation — speakers and pronouns (P12-4)

- **Version:** v1 (P12-4a, next-level §6.8, D-167). Added to the Dubbing translation's system text — v1 or v2 — in
  every batch of a job that has a cast (C-4, D-197: the system text stays the same from batch to batch, for Gemini's
  implicit cache); a batch with no speaker sends the request of before, byte for byte.
- **Used when:** flag `labs.speakerDub` is on when the Translate job of a **Dubbing** project starts and the project has
  speakers (✨ Find speakers, P12-2, or set by hand, P12-3). The job keeps what it was given (`TranslateRequest.cast`), so a
  resumed job asks the same.
- **Code:** `SubtitleTranslator.CAST_RULE`; the request part is built by `core/dubbing/DubCast` and
  `SubtitleTranslator.prompt`. `CastPromptFileTest` checks that the block below is the code's text, word for word.

## Request changes

- `speakers`: the speakers of this chunk's lines (and their listeners): `id`, `name` (when there is one), `gender`
  (male / female / unknown), `age` (child / adult / elder / unknown), `relations` (the linked story-memory character's),
  `confirmed` (false = the speaker pass's suggestion).
- Each line: `speaker` and `listener` ids. The listener = the speaker of the nearest line said by someone else, at most
  `config/pronouns.json` `listenerGapMs` (8 s) away; none when nobody is near.
- `pronouns`: the §6.8 table from `config/pronouns.json` (the first word of each list) for a male and a female speaker.
- `pairs`: the register (polite / close) a speaker → listener pair of this chunk already keeps in the Burmese lines
  (what most of its lines use; lint L11 uses the same count).

## System text (appended)

```text
speakers says who talks: a line's speaker and listener are ids in speakers (confirmed false = a suggestion that may be wrong). Choose the Burmese words for "I" and "you" from pronouns by the speaker's gender: polite to elders, strangers and anyone the speaker respects; close between friends and close family, and to someone younger. A speaker of unknown gender gets no word for "I" or "you": use the name or the role instead. A speaker → listener pair keeps one register in every line; pairs gives the register a pair already has.
```
