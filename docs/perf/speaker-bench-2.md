<!-- Second try (run 46489672028): each line as its own clip, no words, one voice sample per known speaker, line gender checked (D-162). -->
# Speaker bench (P12-0) — next-level §8

Date: 2026-11-30 · model: gemini-3.5-flash-lite · prompt: `docs/prompts/speaker-pass.md` v1

Gate: speaker ≥ 85 %, gender ≥ 90 % over all lines → **not passed**

| Clip | Lines | Speakers (truth / found) | Speaker right | Gender right | Unsure | Unresolved |
|---|---|---|---|---|---|---|
| clip-1 | 14 | 2 / 2 | 11 / 14 (79 %) | 11 / 14 (79 %) | 0 | 0 |
| clip-2 | 16 | 3 / 2 | 8 / 16 (50 %) | 11 / 16 (69 %) | 0 | 0 |
| clip-3 | 18 | 4 / 5 | 11 / 18 (61 %) | 14 / 18 (78 %) | 0 | 0 |
| **All** | 48 | 9 / 9 | 30 / 48 (63 %) | 36 / 48 (75 %) | 0 | 0 |

Unsure and unresolved lines count as wrong. Ids are matched to the script's names one to one, the best way.

## Lines

| Clip | Line | Truth | Answer | Gender | Speaker ok |
|---|---|---|---|---|---|
| clip-1 | 1 | MARK | S1 → ANNA | FEMALE | no |
| clip-1 | 2 | ANNA | S2 → MARK | MALE | no |
| clip-1 | 3 | MARK | S1 → ANNA | FEMALE | no |
| clip-1 | 4 | MARK | S2 → MARK | MALE | yes |
| clip-1 | 5 | ANNA | S1 → ANNA | FEMALE | yes |
| clip-1 | 6 | MARK | S2 → MARK | MALE | yes |
| clip-1 | 7 | ANNA | S1 → ANNA | FEMALE | yes |
| clip-1 | 8 | MARK | S2 → MARK | MALE | yes |
| clip-1 | 9 | ANNA | S1 → ANNA | FEMALE | yes |
| clip-1 | 10 | MARK | S2 → MARK | MALE | yes |
| clip-1 | 11 | ANNA | S1 → ANNA | FEMALE | yes |
| clip-1 | 12 | MARK | S2 → MARK | MALE | yes |
| clip-1 | 13 | MARK | S2 → MARK | MALE | yes |
| clip-1 | 14 | ANNA | S1 → ANNA | FEMALE | yes |
| clip-2 | 1 | WANG | S1 → WANG | MALE | yes |
| clip-2 | 2 | CHEN | S1 → WANG | MALE | no |
| clip-2 | 3 | WANG | S2 → MEI | FEMALE | no |
| clip-2 | 4 | CHEN | S2 → MEI | FEMALE | no |
| clip-2 | 5 | MEI | S1 → WANG | MALE | no |
| clip-2 | 6 | WANG | S1 → WANG | MALE | yes |
| clip-2 | 7 | MEI | S2 → MEI | FEMALE | yes |
| clip-2 | 8 | CHEN | S2 → MEI | FEMALE | no |
| clip-2 | 9 | WANG | S1 → WANG | MALE | yes |
| clip-2 | 10 | MEI | S2 → MEI | FEMALE | yes |
| clip-2 | 11 | WANG | S1 → WANG | MALE | yes |
| clip-2 | 12 | CHEN | S1 → WANG | MALE | no |
| clip-2 | 13 | CHEN | S1 → WANG | MALE | no |
| clip-2 | 14 | WANG | S1 → WANG | MALE | yes |
| clip-2 | 15 | MEI | S2 → MEI | FEMALE | yes |
| clip-2 | 16 | WANG | S2 → MEI | FEMALE | no |
| clip-3 | 1 | LILY | S1 → LILY | FEMALE | yes |
| clip-3 | 2 | SONIA | S2 → ? | FEMALE | no |
| clip-3 | 3 | LILY | S1 → LILY | FEMALE | yes |
| clip-3 | 4 | RYAN | S1 → LILY | FEMALE | no |
| clip-3 | 5 | ARIA | S4 → ARIA | FEMALE | yes |
| clip-3 | 6 | SONIA | S5 → SONIA | FEMALE | yes |
| clip-3 | 7 | RYAN | S3 → RYAN | MALE | yes |
| clip-3 | 8 | ARIA | S4 → ARIA | FEMALE | yes |
| clip-3 | 9 | LILY | S1 → LILY | FEMALE | yes |
| clip-3 | 10 | ARIA | S1 → LILY | FEMALE | no |
| clip-3 | 11 | LILY | S3 → RYAN | MALE | no |
| clip-3 | 12 | LILY | S1 → LILY | FEMALE | yes |
| clip-3 | 13 | RYAN | S5 → SONIA | FEMALE | no |
| clip-3 | 14 | SONIA | S5 → SONIA | FEMALE | yes |
| clip-3 | 15 | ARIA | S5 → SONIA | FEMALE | no |
| clip-3 | 16 | SONIA | S5 → SONIA | FEMALE | yes |
| clip-3 | 17 | RYAN | S3 → RYAN | MALE | yes |
| clip-3 | 18 | LILY | S3 → RYAN | MALE | no |

## Notes

- Clips: the bench scripts spoken by Edge voices (one voice per person) on a timeline with gaps and light noise — clean studio voices, easier than a film's sound with music and effects; real-film accuracy shows when the user confirms speakers (P12-3).
- Parts of at most 30 s of lines (the app uses 60 s): speakers carry over between parts in every clip — the harder case.
- Models that answered: gemini-3.5-flash-lite; 6 requests; Gemini tokens (upper estimate where the answer gave no usage): 9193 of the 250000 cap.
