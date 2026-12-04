# Dub auditor — ✨ Check lines

- **Version:** v1.
- **Used when:** the user taps **✨ Check lines** on Dubbing's Dub script and confirms what is sent. One
  request per chunk of 30 spoken lines; a chunk whose answer is saved is not sent again while its lines stay the
  same (`<project>/.cache/dub-audit.json`, keyed by id, original, Burmese, limit, speaker, listener and genders).
- **Code:** `ai/dubbing/DubAuditor` (`SYSTEM`, `prompt`, `schema`); the run, cache and results in
  `ui/dubbing/DubAuditModel`. `DubAuditPromptFileTest` checks that the block below is the code's text, word for word.

## Request

- `lang`: the original's language.
- `lines`: each spoken line's `id`, `text` (the original dialogue), `textMy` (what the voice says) and `maxSyllables`
  (its slot seconds × 4 syllables a second, lint's Too long rule) — plus `speaker` and `listener` when a line of the
  chunk has a speaker; then `speakers`, `pronouns` and `pairs` as in the Dubbing translation (`dub-cast.md`).

## Answer (JSON schema)

`{"lines": [{"id", "issues": ["meaning" | "pronoun" | "latin" | "length"], "textMy"}]}`, exactly one item per asked id.

Checked by the shared answer checks: each asked id once; known issue kinds only; a flagged line's `textMy` differs from
the line, is Burmese script, has no Latin left when it says latin and is within `maxSyllables` when it says length.
Invalid ids are asked again on their own (≤ 2 rounds); what stays invalid is reported "not checked", never invented.
Code then keeps a latin flag only while the line has Latin letters, a length flag only while it is over its limit.
Nothing changes until the user applies a suggested line; a line that changed since is not applied.

## System text

```text
You check Burmese (Myanmar Unicode) dub lines against the original film dialogue. For every given id list only these issues: meaning = the Burmese says something the original does not, or drops or changes what it says (a name, a number, who does what to whom); pronoun = a word for "I" or "you" that does not fit the speaker's gender, or the register their speaker → listener pair keeps (see speakers, pronouns and pairs, when given); latin = Latin letters left in the Burmese; length = more Burmese syllables than maxSyllables. Never flag style, word choice or tone. For a line with issues, textMy = the line fixed for those issues only, keeping everything else. For a line without issues, issues is empty and textMy is the line as it is. Return one item for every id, in the same order, with no notes or explanations.
```
