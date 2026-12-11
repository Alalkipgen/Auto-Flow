# Burmese quality

How Auto Flow checks Burmese text and speech without anyone listening: pronunciation, numbers, lint,
AudioCheck, read back, the voice bench, the shared answer checks, story memory and the cost range.
They feed the export pre-flight of every tool. Why: [DECISIONS.md](../DECISIONS.md#burmese-text-and-audio-quality).

**Speech text order:** the user's speak-as text (`speakMy` / `spokenMy`) wins → Pronunciation →
numbers → hash. Pronunciation runs first so entries containing digits (`COVID-19`) win. Captions,
subtitles and saved scripts keep what was written.

## Pronunciation (lexicon)

Library → Pronunciation holds `{written, spoken, inside}` entries.

- Scan left to right; at each position try the longest `written` first; on a match append `spoken`
  and jump past it — inserted text is never scanned again (`A → AB` cannot loop).
- **Latin entry:** the characters before and after must not be Latin letters or digits — `Ann`
  matches in `Ann.` and `Ann's`, never in `Anna`.
- **Myanmar entry:** the match starts and ends on a syllable boundary (`BurmeseSyllables`), never
  inside a syllable. A mixed entry uses each rule on its own edge.
- `inside = true` matches anywhere ("Also inside words"); `false` or an older entry with no value uses
  the boundary rules. An older entry whose matches changed shows "Matches changed" until the user
  chooses.
- A change moves the spoken hash, so affected takes show ⚠ Stale ("Lexicon changed"); nothing is
  re-voiced by itself. `config/lexicon-starter.json` seeds new libraries.

## Numbers as words

"Read numbers as words" is a per-project choice, off by default (its gate failed). `core/text/MyNumberWords` reads integers
0 … 9,999,999 (digits, ဆယ် ရာ ထောင် သောင်း သိန်း သန်း, creaky tone when more digits follow, 10–19
without a leading တစ်, decimals with ဒသမ; Myanmar digits count). `NumberSpeech` sorts every number:

| Kind | Examples | Treatment |
|---|---|---|
| Safe | `15`, `1,500`, `3.5`, `10%`, a number with a unit or counter from `config/speech.json` (ကျပ်, ခုနှစ်, ယောက် …), `$` | converted |
| Ambiguous | `1/2`, `10:30`, `2-1`, `5-10`, ≥ 10,000,000, a leading `0`, dates (`30/11/2026`, `2026-11-30`, `30.11.2026`) | unchanged + a suggestion |
| Skip | URLs, e-mails, `#tags`, `@names`, versions (`v3.5.1`), IDs (`A12`), phone numbers | never touched |

Fixtures: `core/src/commonTest/resources/numbers/my-words.tsv` (e.g. 105 → တစ်ရာ့ငါး, 2025 →
နှစ်ထောင့်နှစ်ဆယ့်ငါး, 250,000 → နှစ်သိန်းငါးသောင်း).

## Burmese lint

`core/text/BurmeseLint` (pure) checks each line's display and speech text; word lists and limits
are in `config/lint.json`. Lint only warns (info or warn) and never blocks.

| Rule | Finds | Fix |
|---|---|---|
| Latin | A–Z left in the speech text after Pronunciation | add a pronunciation · ✨ suggest |
| Other script | Han, kana, Hangul, Thai, Cyrillic, Devanagari … | ✨ fix |
| Zawgyi | likely Zawgyi text | warn only |
| Same ending | the same sentence ending in 3 or more lines in a row | ✨ fix |
| Meta talk | phrases that talk about the video instead of the story | ✨ fix |
| Too long | more than 4.0 syllables a second for its slot | ✨ shorten |
| Number | an ambiguous number left in the speech text | suggestion |
| Repeat | an empty line, or the same text as the line before | warn only |
| Quote | direct-quote marks in reported-speech narration | ✨ fix |
| Formatting | Markdown or stray symbols (`*`, `#`, `_`, `[`, `]`) | stripped |
| Pronoun | a speaker → listener pair switching register | ✨ fix |

**✨ Fix flagged lines** is one approved request; its suggestions are applied line by line.

## AudioCheck

One ffmpeg measuring pass per audio file (take, dub line, mix or export) plus pure-Kotlin parsers,
cached by artifact hash in `.cache/audio-check/`: length, leading and trailing silence, the longest
inner pause, integrated loudness, true peak, loudness range, clipping (3 or more samples in a row at
|x| ≥ 0.999), speech rate (syllables ÷ speaking time) and fit. A file not measured yet (no ffmpeg
yet, the file not written yet, or ffmpeg failed) is measured again when it is shown 30 s or more
later — ffmpeg is tried three times at most. Rules from `config/audio-check.json`:

| Finding | Default rule |
|---|---|
| Quieter / Louder | > 3 LU from the project's median take; an export outside its target ± 1 LU |
| Peak | true peak > −1.0 dBTP |
| Clipping | at least one clipped run |
| Long pause | an inner pause > 1.2 s |
| Lead / Tail | leading > 0.6 s, trailing > 1.0 s |
| Cut off | trailing silence < 60 ms with sound in the last frame |
| Fast / Slow | outside 2.0–7.0 syllables a second |
| No fit | longer than its slot |

Shown as ✓ or ⚠ n on each take. Silence detection can be adaptive (`config/tools.json` `silence`).

## Read back

Generated speech is transcribed with the language pinned to Burmese, up to 10 clips a request, each
between `--- START OF CLIP n ---` and `--- END OF CLIP n ---`. Both sides are normalised (NFC; no
spaces, punctuation or zero-width characters; Myanmar digits → ASCII; numbers → words; Pronunciation
applied to the intended text) and compared on Burmese syllables: **Diff** above 10 % error, **Bad**
above 25 % (`config/tools.json` `readBack`). A cost card comes first (it reads only each WAV's
header); results are cached by take hash as soon as each request is answered, and only the clips of
the request being sent are read, so a long dub's earlier answers survive a failed or stopped request;
it never runs by itself. Read back is evidence of what a recogniser hears, not proof — the UI
says so in one ⓘ line.

With the Burmese on-device speech model downloaded, a take whose text has no number (Burmese or ASCII
digits) is read back on the device instead: no cost card ("Read back on this device"; Read back all
starts at once when every take is heard there, else its card says how many are), one take at a time, kept
in the same cache with model `on-device`. What the device heard is compared by sound — initials of the
same place (က ခ ဂ ဃ; စ ဆ ဇ ဈ; the dental and retroflex stops; ပ ဖ ဗ ဘ; ဏ န; ယ ရ; လ ဠ; ဉ ည), ြ as ျ,
and the finals ‑မ် ‑ံ as ‑န်, ‑ပ် as ‑တ် count as the same — because it writes what it hears, not the
spelling (`docs/perf/on-device-asr-burmese.md`, Uses).

## Voice bench

Five fixed Burmese sentences (`docs/perf/voice-bench/sentences.my.txt`: a name, numbers, a long
sentence, a question, a loanword) spoken by every Burmese voice the app offers, at 1.00–1.25× made
locally with the same `atempo` as Smart Fit; each take gets AudioCheck, read-back error and a
waveform. The default voice is the lowest error at 1.00×; a speed-up is allowed only up to the
highest speed within +0.02 error with no new findings. The bench kept voice speed-up off (1.0) and
the picture slow-down at 0.8×. Runs in `live-ai.yml` (see [TESTING.md](../TESTING.md#live-ai-runs)).

## Shared answer checks

One helper validates every multi-item AI answer: each expected id exactly once, no unknown or
duplicate ids, no blank text, no foreign script, lengths within bounds. A repair asks again only for
the invalid ids, at most 2 rounds; anything still invalid is shown to the user — never dropped, never
invented. A refusal (`blockReason` / `finishReason`) becomes one plain notice, keeps finished parts
and offers Skip this part or Edit the text and try again. Used by translation, read back, lint fixes,
speakers, the beat ledger and Write script.

## Story memory

A project's characters can carry `castId`, gender, age group, relations, a locked Burmese name and
`confirmed` (false for AI-made facts, true for the user's). Only confirmed facts go into prompts as
locked context; suggested ones go as hints marked unconfirmed.

## Speakers and pronouns

`config/pronouns.json`:

| Speaker | "I" polite · close | "you" polite · close |
|---|---|---|
| male | ကျွန်တော် · ငါ | ခင်ဗျား · မင်း |
| female | ကျွန်မ · ငါ | ရှင် · နင် |
| unknown | no pronoun; name or role | no pronoun; name or role |

A speaker → listener pair keeps one register through the project unless the user changes it; elders
and strangers default to polite.

## Cost range and budget

`CostEstimate` gives tokens low–high, requests, upload size and time from `config/models.json`
(tokens per frame, audio tokens per second, fps), shown as a range (× 0.8 … × 1.3), never one exact
price; the real usage of each run is recorded. Settings → AI has an optional budget per run (off by
default) and a confirm above `ai.confirmTokensPerRun` (300 k): before each request, the high end of
its estimate plus the usage so far is checked, and a run that would pass the budget stops and asks.
The budget cannot promise exactly-once billing: if the app dies after the provider accepted a request
but before the answer was saved, the resumed job sends it again.

## Quality pre-flight

Lint, numbers, AudioCheck and read back appear as export warnings with their lines (`Reason` LINT,
NUMBERS, AUDIO, READ_BACK, NOT_READ_BACK, MIX), each with Fix →. They warn; only the tool's own
blocking rules stop an export.
