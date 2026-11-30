# Speaker pass — prompt v1

- **Version:** v1 (P12-0, next-level §8, D-162). Benched by P12-0 (`docs/perf/speaker-bench.md`); the Dubbing job
  (P12-2) sends the same request.
- **Request:** the lines of up to 60 s of source (at most 30), each as its **own clip** (the line ± 0.15 s, 16 kHz mono
  WAV, inline) between `--- START OF LINE n ---` and `--- END OF LINE n ---`; before them one **voice sample** per known
  speaker (their earlier line closest to 3 s) between `--- VOICE OF Sn ---` and `--- END OF VOICE OF Sn ---`; then this
  text: the rules below, a language hint, the **known speakers** (id, gender, age group, the name only when the user
  confirmed it, the voice description an earlier answer gave), the line numbers and, in a repair round, the note of
  §6.7. The words of the lines are **not** sent: who speaks is told by the voice.
- **Answer:** `{"lines":[{"n","heard","gender","speaker"}],"speakers":[{"id","gender","age","voice"}]}` with a JSON schema,
  in that order: each line's words and voice gender come before its speaker is named. Checked
  in code (`ai/speakers/SpeakerPass`): every line once; its speaker a listed id or `unsure`; the line's voice gender
  not against its speaker's. Repair asks only the invalid lines (≤ 2 rounds); the rest stays unresolved. A confirmed
  speaker is never changed. All answers are suggestions (R7).
- **Code:** `ai/speakers/SpeakerPrompt.INSTRUCTIONS`; `SpeakerPromptFileTest` checks that the block below is the
  code's text, word for word.

## Rules text

```text
Each numbered clip above is one spoken line of a film or video, in the order they are said, between its markers (--- START OF LINE n --- and --- END OF LINE n ---). Say who speaks each line.
Rules:
1. For every line, in this order: write the words you hear in its clip (heard), give the gender of that voice (MALE, FEMALE or UNKNOWN), then say who speaks it (speaker).
2. Decide who speaks by comparing the voice with the other clips and with the known speakers' voice samples (--- VOICE OF Sn ---): pitch, timbre, accent. Never decide by the order of the lines: one person often says several lines in a row, and people do not simply take turns.
3. Use a known speaker's id for their voice. Give a new id (the next free S number) only to a voice that is none of them.
4. Then, for every speaker you used, give the gender (MALE, FEMALE or UNKNOWN), the age group (CHILD, ADULT, ELDER or UNKNOWN) and a short English description of the voice that helps to recognise it later.
5. When you cannot tell who says a line (too short, overlapping or noisy), answer "unsure" for it instead of guessing.
6. Answer every line number exactly once.
```

## Why

- Voices, not words or turns: dubbing needs one voice per person. The first bench try sent the whole part's sound with
  each line's time and words; the model mostly gave the speakers in turns (S1, S2, S1, …) — see
  `docs/perf/speaker-bench.md`. One clip per line, without words, makes it compare voices.
- A voice sample per known speaker carries them from one request to the next by sound, not only by a description.
- The line's own voice gender, checked against its speaker's in code, catches a line given to the wrong person. The
  second try asked it after the speaker and the model only repeated the speaker's gender; now the words heard and the
  gender come first, the speaker last (structured answers are written in schema order).
- `unsure` instead of a guess: an unsure line is shown for the user to pick (P12-3); a wrong guess is not.
- Bench result after four tries (`docs/perf/speaker-bench.md`): speaker 88 %, gender 65 % — the gate (85 % / 90 %) is not
  passed, so `labs.speakerDub` stays off by default and the user confirms each speaker's gender (P12-3).
