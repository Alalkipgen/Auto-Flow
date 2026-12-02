# Smart read-back (C-2) and its gate (G-RB)

Phase 15 F2 (spec [`v1-final-plan.md`](../specs/v1-final-plan.md) C-2 and §7 G-RB, D-194). Decision: D-196. **Result: G-RB failed (53 %); the pick is deleted (R-1) — Read back all reads every take, as before.**

## What C-2 tried (deleted)

**Read back all** on the Recap and Dubbing Voice steps was to first offer the takes worth a request
(`core/quality/ReadBackPick`, the same on Android, Windows and Linux; the code is in commit `5d3c2fb4`):

- every take of a **Gemini voice** (it can drop or add words);
- of the other voices (Edge, a recording) the **risky lines**: a number (any digit), a name (Latin letters or a word of
  the project's Lexicon) or a long line (≥ `readBack.longSyllables` = 30 syllables — twice a dubbing line's median: 15
  syllables, p90 21–22, in the prompt evals' 158 dubbing / subtitle lines);
- **`readBack.samplePercent` = 5 %** of the rest (rounded up, at least one), chosen by the take's hash, so the same takes
  come each time and a take once read is never asked again.

The card was to say how many of how many and why, with the cost of both; **Read back n** to send the pick, **All m
takes** every take not read yet.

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

Run: `live-ai.yml` suite `voice-bench`, `part = readback` (`ReadBackVoiceBenchLiveTest`, deleted after the run; ≈ 15 000 tokens).

## Run

2026-12-02, `live-ai.yml` run 46951603831 (suite `voice-bench`, `part = readback`, primary key), 13 666 Gemini tokens
(TTS not counted). Full table: [`read-back/run-2026-12-02.md`](read-back/run-2026-12-02.md); what was heard:
[`read-back/heard-2026-12-02.tsv`](read-back/heard-2026-12-02.tsv).

| | Takes sent | Bad found | Caught by the pick | Requests | Tokens |
|---|---|---|---|---|---|
| Every line (10 a request) | 60 | 32 (DIFF 15, BAD 17) | — | 6 | 9 961 |
| Smart pick (30 a request) | 24 | — | **17 of 32 = 53 %** | 1 | 3 705 |

- Seeded bad takes: 6 of 6 caught. Natural bad takes: 11 of 26 caught — every miss is an Edge take (Thiha / Nilar) of a
  plain line: 16 of the 38 plain Edge takes (42 %) came back DIFF or BAD.
- The 30-a-request reading agreed with the 10-a-request one on all 24 takes both read (bad or not; one BAD → DIFF).
- **G-RB: FAIL** (≥ 95 % to pass).

### Fix round (replayed on this run's verdicts, no second run)

What the 15 misses have in common: 8 hold a cast name in Myanmar letters (ရူအီ, ကင်တာ, စိုး, ဒေါ်ခင်) that a Lexicon
could list; 3 are long-ish (16–25 syllables); the other 4 are short plain lines (10–14 syllables: 11, 19, 40, 46) with
nothing in common. Adding rules one by one:

| Pick | Takes sent | Caught |
|---|---|---|
| Shipped (Gemini voice, number, Latin name, ≥ 30 syllables, 5 %) | 24 / 60 | 53 % |
| + cast names | 41 / 60 | 81 % |
| + cast names + ≥ 16 syllables | 52 / 60 | 91 % |
| + cast names + ≥ 13 syllables | 57 / 60 | 94 % |
| + cast names + ≥ 16 syllables + lists (two or more ၊) | 55 / 60 | 97 % (fitted to this set) |

A pick that catches 95 % has to send ≥ 55 of 60 takes (−8 % instead of the −80 % the spec estimated) and is fitted to the
set it was tested on. Edge's Burmese takes go wrong too often and too evenly for a cheap pick, so reading every take is
what catches them. **Decision (R-1): the pick is deleted** — `ReadBackPick`, its card, `readBack.longSyllables` /
`samplePercent`, the bench (`ReadBackGate`, `ReadBackVoiceBenchLiveTest`); `readBack.clipsPerRequest` stays 10 (the gate
tied 30 to a pass). The seeded set, this run and the doc stay as the record.
