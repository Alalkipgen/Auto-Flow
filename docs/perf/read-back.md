# Smart read-back (C-2) and its gate (G-RB)

Phase 15 F2 (spec [`v1-final-plan.md`](../specs/v1-final-plan.md) C-2 and §7 G-RB, D-194). Decision: D-196.

## What C-2 changes

**Read back all** on the Recap and Dubbing Voice steps first offers the takes worth a request
(`core/quality/ReadBackPick`, the same on Android, Windows and Linux):

- every take of a **Gemini voice** (it can drop or add words);
- of the other voices (Edge, a recording) the **risky lines**: a number (any digit), a name (Latin letters or a word of
  the project's Lexicon) or a long line (≥ `readBack.longSyllables` = 30 syllables — twice a dubbing line's median: 15
  syllables, p90 21–22, in the prompt evals' 158 dubbing / subtitle lines);
- **`readBack.samplePercent` = 5 %** of the rest (rounded up, at least one), chosen by the take's hash, so the same takes
  come each time and a take once read is never asked again.

The card says how many of how many and why, with the cost of both; **Read back n** sends the pick, **All m takes** every
take not read yet. The single-take ✨ Read back is unchanged.

## G-RB (criteria fixed before the run)

Seeded set [`read-back/lines.tsv`](read-back/lines.tsv): 60 lines — 54 dubbing / subtitle lines Gemini wrote in the prompt
evals (12 with numbers, picked with a fixed seed), 6 written with Latin names; 6 spoken by Kore (Gemini TTS), the rest by
Edge Thiha / Nilar in turn. Six seeds speak something else than their text: a number changed (lines 18, 21, 41) or left
out (58), a sentence left out (6, Gemini), a name changed (1). Every other bad take is natural.

1. Every take is read back the D-143 way (10 clips a request): **bad** = DIFF or BAD.
2. The smart pick (the shipped settings) is read back 30 clips a request — the batch C-2 would ship.
3. **Caught** = a bad take the pick sent whose smart reading is DIFF or BAD too.
4. **Pass: caught ≥ 95 % of bad.** Reported apart: seeded and natural bad takes, tokens and requests of both.

Pass → `readBack.clipsPerRequest` 10 → 30. Fail → one fix round (e.g. what the misses have in common), then R-1: the
pick is deleted and Read back all reads every take again.

Run: `live-ai.yml` suite `voice-bench`, `part = readback` (`ReadBackVoiceBenchLiveTest`; ≈ 15 000 tokens).

## Run

(added after the run)
