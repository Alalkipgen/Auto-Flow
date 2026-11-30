<!-- Fourth and last try (Live AI test run 46493234308, second key): the final P12-0 report. Earlier tries: speaker-bench-1.md … speaker-bench-3.md. -->
# Speaker bench (P12-0) — next-level §8

Date: 2026-11-30 · model: gemini-3.5-flash-lite, gemini-3.5-flash · prompt: `docs/prompts/speaker-pass.md` v1

Gate: speaker ≥ 85 %, gender ≥ 90 % over all lines → **not passed**

| Clip | Lines | Speakers (truth / found) | Speaker right | Gender right | Unsure | Unresolved |
|---|---|---|---|---|---|---|
| clip-1 | 14 | 2 / 2 | 13 / 14 (93 %) | 1 / 14 (7 %) | 0 | 0 |
| clip-2 | 16 | 3 / 3 | 15 / 16 (94 %) | 15 / 16 (94 %) | 0 | 0 |
| clip-3 | 18 | 4 / 4 | 14 / 18 (78 %) | 15 / 18 (83 %) | 0 | 0 |
| **All** | 48 | 9 / 9 | 42 / 48 (88 %) | 31 / 48 (65 %) | 0 | 0 |

Unsure and unresolved lines count as wrong. Ids are matched to the script's names one to one, the best way.

## Lines

| Clip | Line | Truth | Answer | Gender | Speaker ok |
|---|---|---|---|---|---|
| clip-1 | 1 | MARK | S1 → MARK | FEMALE | yes |
| clip-1 | 2 | ANNA | S2 → ANNA | MALE | yes |
| clip-1 | 3 | MARK | S2 → ANNA | MALE | no |
| clip-1 | 4 | MARK | S1 → MARK | FEMALE | yes |
| clip-1 | 5 | ANNA | S2 → ANNA | MALE | yes |
| clip-1 | 6 | MARK | S1 → MARK | FEMALE | yes |
| clip-1 | 7 | ANNA | S2 → ANNA | MALE | yes |
| clip-1 | 8 | MARK | S1 → MARK | FEMALE | yes |
| clip-1 | 9 | ANNA | S2 → ANNA | MALE | yes |
| clip-1 | 10 | MARK | S1 → MARK | FEMALE | yes |
| clip-1 | 11 | ANNA | S2 → ANNA | MALE | yes |
| clip-1 | 12 | MARK | S1 → MARK | FEMALE | yes |
| clip-1 | 13 | MARK | S1 → MARK | FEMALE | yes |
| clip-1 | 14 | ANNA | S2 → ANNA | MALE | yes |
| clip-2 | 1 | WANG | S1 → WANG | MALE | yes |
| clip-2 | 2 | CHEN | S2 → CHEN | MALE | yes |
| clip-2 | 3 | WANG | S1 → WANG | MALE | yes |
| clip-2 | 4 | CHEN | S2 → CHEN | MALE | yes |
| clip-2 | 5 | MEI | S3 → MEI | FEMALE | yes |
| clip-2 | 6 | WANG | S1 → WANG | MALE | yes |
| clip-2 | 7 | MEI | S3 → MEI | FEMALE | yes |
| clip-2 | 8 | CHEN | S3 → MEI | FEMALE | no |
| clip-2 | 9 | WANG | S1 → WANG | MALE | yes |
| clip-2 | 10 | MEI | S3 → MEI | FEMALE | yes |
| clip-2 | 11 | WANG | S1 → WANG | MALE | yes |
| clip-2 | 12 | CHEN | S2 → CHEN | MALE | yes |
| clip-2 | 13 | CHEN | S2 → CHEN | MALE | yes |
| clip-2 | 14 | WANG | S1 → WANG | MALE | yes |
| clip-2 | 15 | MEI | S3 → MEI | FEMALE | yes |
| clip-2 | 16 | WANG | S1 → WANG | MALE | yes |
| clip-3 | 1 | LILY | S1 → LILY | FEMALE | yes |
| clip-3 | 2 | SONIA | S2 → SONIA | FEMALE | yes |
| clip-3 | 3 | LILY | S1 → LILY | FEMALE | yes |
| clip-3 | 4 | RYAN | S2 → SONIA | FEMALE | no |
| clip-3 | 5 | ARIA | S3 → ARIA | FEMALE | yes |
| clip-3 | 6 | SONIA | S2 → SONIA | FEMALE | yes |
| clip-3 | 7 | RYAN | S2 → SONIA | FEMALE | no |
| clip-3 | 8 | ARIA | S3 → ARIA | FEMALE | yes |
| clip-3 | 9 | LILY | S1 → LILY | FEMALE | yes |
| clip-3 | 10 | ARIA | S1 → LILY | FEMALE | no |
| clip-3 | 11 | LILY | S1 → LILY | FEMALE | yes |
| clip-3 | 12 | LILY | S1 → LILY | FEMALE | yes |
| clip-3 | 13 | RYAN | S2 → SONIA | FEMALE | no |
| clip-3 | 14 | SONIA | S2 → SONIA | FEMALE | yes |
| clip-3 | 15 | ARIA | S3 → ARIA | FEMALE | yes |
| clip-3 | 16 | SONIA | S2 → SONIA | FEMALE | yes |
| clip-3 | 17 | RYAN | S4 → RYAN | MALE | yes |
| clip-3 | 18 | LILY | S1 → LILY | FEMALE | yes |

## Notes

- Clips: the bench scripts spoken by Edge voices (one voice per person) on a timeline with gaps and light noise — clean studio voices, easier than a film's sound with music and effects; real-film accuracy shows when the user confirms speakers (P12-3).
- Parts of at most 30 s of lines (the app uses 60 s): speakers carry over between parts in every clip — the harder case.
- Models tried in order: gemini-3.5-flash, gemini-flash-latest, gemini-3.5-flash-lite; tries per answered request: 6, 1, 1, 1, 1, 1 (more than 1 = an earlier model was busy or at its limit).
- Models that answered: gemini-3.5-flash-lite, gemini-3.5-flash; 6 requests; Gemini tokens (upper estimate where the answer gave no usage): 13877 of the 250000 cap.

## All four tries

| Try | Live AI run | What was sent | Speaker right | Gender right | Tokens |
|---|---|---|---|---|---|
| 1 | 46487343266 | the whole part's sound, each line's times and words | 33 / 48 (69 %) | 32 / 48 (67 %) | 8 201 |
| 2 | 46489672028 | each line's own sound, no words; one voice sample per known speaker | 30 / 48 (63 %) | 36 / 48 (75 %) | 9 193 |
| 3 | 46490783843 | as 2, second key (gemini-3.5-flash answered 4 of 6) | 37 / 48 (77 %) | 39 / 48 (81 %) | 13 484 |
| 4 | 46493234308 | as 3, and each line's words and voice gender asked before its speaker | **42 / 48 (88 %)** | **31 / 48 (65 %)** | 13 877 |

About 45 000 Gemini tokens in all (each run capped at 250 000).

## What this means

- **Gate not passed** (speaker 88 % ≥ 85 % ✓ on the last try, gender 65 % < 90 % ✗): `labs.speakerDub` stays off by default (next-level §8 exit). Phase 12 goes on behind the flag; every answer stays a suggestion the user confirms (P12-3).
- Who speaks: the per-line prompt (try 4) groups the lines well — 13 / 14, 15 / 16 and 14 / 18; the misses are mostly a man's line put with a woman (clip-3, RYAN → SONIA).
- Gender is the weak part, and it is wrong per speaker, not per line: in try 4, 13 of clip-1's 14 lines are grouped right but both speakers' genders are swapped (13 of the 17 gender misses). One confirmation per speaker (P12-3) fixes such a miss for all its lines.
- The answers change from try to try with the same clips (clip-1's first line: male in try 1, female in tries 3 and 4), and with the model that answers (the first models in the list were busy for some requests).
- Pitch measured by code is not a usable gender rule here: a YIN measure of every line (median, 40 ms frames) gives MARK (en-US-Guy, a man) 143–211 Hz, ANNA (en-US-Jenny) 168–192 Hz, CHEN (zh-CN-Yunxi, a young man) 167–225 Hz, RYAN (en-GB-Ryan) 132–224 Hz — the men and women overlap, so it was left out.
- The clips are Edge voices, clean and without music: a film is harder. The answers were never listened to by anyone (R4); the truth is the scripts' names (Q-58).
