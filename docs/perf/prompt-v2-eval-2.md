# Prompt v2 eval — run 2, revised Dubbing and Subtitles rules (P11-8d)

Run 2026-11-30 on `docs/perf/prompt-eval/eval-set.json` (5 transcripts × Recap script, Dubbing and Subtitles translation × v1 / v2, each output audited once for meaning drift). Written by `PromptEvalLiveTest` (Live AI test, suite = prompt-eval).

> **Run 2 (P11-8d, D-161).** Same eval set; v1 unchanged; v2 with the revised Dubbing and Subtitles rules (the Recap rules unchanged). Outputs: `prompt-eval/outputs-2.json`. Against run 1 (`prompt-v2-eval.md`): v2 Dubbing L6 (too long) 24 → 20 and its ID / number losses 2 → 0, but its L4 (same endings) 5 → 8; v2 Subtitles lost a line (t4 l4, with the name စိုး). The unchanged prompts moved too (v1 all tasks 55 → 45; v2 Recap 4 → 11), and only gemini-3.5-flash-lite / gemini-flash-latest answered this time (run 1 also had gemini-3.5-flash), so one run per version is noisy. Result: still failed; `prompts.v2` stays opt-in.

## Gate (machine checks)

| Check | v1 | v2 | Needed | Result |
|---|---|---|---|---|
| Lint findings, all tasks | 45 | 39 | ≥ 50 % fewer (13 % fewer) | ✗ |
| ID / name / number regressions | — | 2 | 0 | ✗ |
| Meaning-drift findings (15 audited pairs, 0 without a valid audit) | 17 | 14 | v2 ≤ v1 | ✓ |

Compared: 15 v1 / v2 pairs; 0 left out because the token cap was reached.

**Machine gate failed.** `prompts.v2` stays opt-in (Self-test → Preview features): it becomes the default only when this gate passes **and** the owner's blind reading (`prompt-v2-reading.md`) prefers v2 or rates it equal with no more "meaning wrong" marks than v1. Owner reading: not asked again — the machine gate failed. This was the second and last prompt-eval run P11-8b allows.

## Lint findings by task and rule

| Task | Prompt | Lines | L1 | L2 | L3 | L4 | L5 | L6 | L7 | L8 | L9 | L10 | All | Per 100 lines |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| t1 recap | v1 | 4 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 1 | 25.00 |
| t1 recap | v2 | 4 | 0 | 2 | 0 | 4 | 0 | 0 | 0 | 0 | 0 | 0 | 6 | 150.00 |
| t1 dub | v1 | 8 | 0 | 0 | 0 | 0 | 0 | 4 | 0 | 0 | 0 | 0 | 4 | 50.00 |
| t1 dub | v2 | 8 | 0 | 0 | 0 | 0 | 0 | 5 | 0 | 0 | 0 | 0 | 5 | 62.50 |
| t1 subtitles | v1 | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t1 subtitles | v2 | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t2 recap | v1 | 4 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t2 recap | v2 | 4 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t2 dub | v1 | 8 | 0 | 0 | 0 | 0 | 0 | 8 | 0 | 0 | 0 | 0 | 8 | 100.00 |
| t2 dub | v2 | 8 | 0 | 0 | 0 | 0 | 0 | 4 | 0 | 0 | 0 | 0 | 4 | 50.00 |
| t2 subtitles | v1 | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t2 subtitles | v2 | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t3 recap | v1 | 4 | 0 | 0 | 0 | 3 | 0 | 0 | 0 | 0 | 0 | 0 | 3 | 75.00 |
| t3 recap | v2 | 4 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t3 dub | v1 | 8 | 0 | 0 | 0 | 8 | 0 | 8 | 0 | 0 | 0 | 0 | 16 | 200.00 |
| t3 dub | v2 | 8 | 0 | 0 | 0 | 8 | 0 | 5 | 0 | 0 | 0 | 0 | 13 | 162.50 |
| t3 subtitles | v1 | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t3 subtitles | v2 | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t4 recap | v1 | 4 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 2 | 0 | 0 | 2 | 50.00 |
| t4 recap | v2 | 4 | 0 | 0 | 0 | 4 | 0 | 0 | 0 | 0 | 0 | 0 | 4 | 100.00 |
| t4 dub | v1 | 8 | 1 | 0 | 0 | 0 | 0 | 5 | 0 | 0 | 0 | 0 | 6 | 75.00 |
| t4 dub | v2 | 8 | 0 | 0 | 0 | 0 | 0 | 2 | 0 | 0 | 0 | 0 | 2 | 25.00 |
| t4 subtitles | v1 | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t4 subtitles | v2 | 7 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t5 recap | v1 | 4 | 0 | 2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 2 | 50.00 |
| t5 recap | v2 | 4 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 1 | 25.00 |
| t5 dub | v1 | 8 | 0 | 0 | 0 | 0 | 0 | 3 | 0 | 0 | 0 | 0 | 3 | 37.50 |
| t5 dub | v2 | 8 | 0 | 0 | 0 | 0 | 0 | 4 | 0 | 0 | 0 | 0 | 4 | 50.00 |
| t5 subtitles | v1 | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t5 subtitles | v2 | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |

## Preservation, length and drift

| Task | Prompt | IDs missing | Names missing | Numbers missing | Mean length / target | Over target | Added | Dropped | Changed | Error |
|---|---|---|---|---|---|---|---|---|---|---|
| t1 recap | v1 | 0 | 0 | 3 | 0.50 | 0 | 1 | 0 | 1 |  |
| t1 recap | v2 | 0 | 0 | 0 | 0.53 | 0 | 0 | 0 | 4 |  |
| t1 dub | v1 | 0 | 0 | 0 | 1.09 | 4 | 0 | 0 | 0 |  |
| t1 dub | v2 | 0 | 0 | 0 | 1.21 | 5 | 0 | 0 | 0 |  |
| t1 subtitles | v1 | 0 | 0 | 0 | — | 0 | 0 | 0 | 0 |  |
| t1 subtitles | v2 | 0 | 0 | 0 | — | 0 | 0 | 0 | 0 |  |
| t2 recap | v1 | 0 | 0 | 2 | 0.54 | 0 | 0 | 0 | 0 |  |
| t2 recap | v2 | 0 | 0 | 0 | 0.55 | 0 | 1 | 0 | 0 |  |
| t2 dub | v1 | 0 | 0 | 1 | 1.31 | 8 | 0 | 0 | 0 |  |
| t2 dub | v2 | 0 | 0 | 0 | 1.04 | 4 | 0 | 0 | 0 |  |
| t2 subtitles | v1 | 0 | 0 | 0 | — | 0 | 0 | 0 | 0 |  |
| t2 subtitles | v2 | 0 | 0 | 0 | — | 0 | 0 | 0 | 0 |  |
| t3 recap | v1 | 0 | 0 | 5 | 0.58 | 0 | 0 | 0 | 0 |  |
| t3 recap | v2 | 0 | 0 | 1 | 0.58 | 0 | 0 | 0 | 0 |  |
| t3 dub | v1 | 0 | 0 | 5 | 1.26 | 8 | 0 | 0 | 0 |  |
| t3 dub | v2 | 0 | 0 | 0 | 1.14 | 5 | 0 | 0 | 2 |  |
| t3 subtitles | v1 | 0 | 0 | 5 | — | 0 | 0 | 0 | 0 |  |
| t3 subtitles | v2 | 0 | 0 | 0 | — | 0 | 0 | 0 | 1 |  |
| t4 recap | v1 | 0 | 2 | 3 | 0.17 | 0 | 0 | 9 | 0 |  |
| t4 recap | v2 | 0 | 0 | 0 | 0.47 | 0 | 1 | 0 | 1 |  |
| t4 dub | v1 | 0 | 0 | 1 | 1.12 | 5 | 0 | 0 | 0 |  |
| t4 dub | v2 | 0 | 0 | 1 | 1.02 | 2 | 0 | 0 | 0 |  |
| t4 subtitles | v1 | 0 | 0 | 1 | — | 0 | 0 | 0 | 1 |  |
| t4 subtitles | v2 | 1 | 1 | 1 | — | 0 | 0 | 2 | 1 |  |
| t5 recap | v1 | 0 | 0 | 5 | 0.48 | 0 | 1 | 0 | 1 |  |
| t5 recap | v2 | 0 | 0 | 0 | 0.39 | 0 | 0 | 0 | 0 |  |
| t5 dub | v1 | 0 | 0 | 2 | 1.01 | 3 | 0 | 0 | 0 |  |
| t5 dub | v2 | 0 | 0 | 0 | 1.02 | 4 | 0 | 0 | 1 |  |
| t5 subtitles | v1 | 0 | 0 | 2 | — | 0 | 1 | 0 | 2 |  |
| t5 subtitles | v2 | 0 | 0 | 1 | — | 0 | 0 | 0 | 0 |  |

## Regressions (kept by v1, lost by v2)

- t4 subtitles id:l4
- t4 subtitles name:စိုး@l4

## Drift findings

- **t1 recap v1:** added — The output adds that all three fishermen survived safely in the final scene.; changed — The output changes who says the storm will hit before midnight from the speaker to Mira.
- **t1 recap v2:** changed — Scene 1 changes who is speaking and who is being spoken to regarding the storm and lamp. / Scene 2 changes the speaker and listener attribution for the lines about the boat and the father's words. / Scene 3 changes who speaks the lines about the generator and the oil, and changes who decides to use the mirrors. / Scene 4 changes who speaks the lines about making it and keeping the promise.
- **t2 recap v2:** added — Scene 3 adds that it is amazing that gate 6 is open.
- **t3 dub v2:** changed — In line 1, "One hive" is translated as "half a plate" and "bees" as "bugs". / In line 8, "the hive" is translated as "the plate".
- **t3 subtitles v2:** changed — The output incorrectly translates bees as fireflies in the first sentence.
- **t4 recap v1:** dropped — The watch was in room 204 at 10:15. / It was my husband's watch, from 1987. / Daw Khin, who had the key that night? / Only the cleaner and me, Inspector Soe. / The window was open. / But it is the fourth floor. / Then the thief never left the room. / The watch is in your pocket, Daw Khin. / I only wanted the insurance money.
- **t4 recap v2:** added — The output specifies the watch is made of gold.; changed — The source says the thief never left the room, whereas the output states Inspector Soe concluded this.
- **t4 subtitles v1:** changed — The translation changes who had the key that night to who owned the key.
- **t4 subtitles v2:** dropped — Inspector Soe asked who had the key that night, but the output omits the inspector's name. / Line 4 where the cleaner and Daw Khin are mentioned is completely omitted from the output.; changed — The source asks who had the key, but the output asks who owned the key.
- **t5 recap v1:** added — The output mentions Mohinga in the first scene which the source does not.; changed — The output changes who made the dish in the final scene from the speaker's mother to Grandma Nu's mother.
- **t5 dub v2:** changed — The output changed egg to egg and various fritters.
- **t5 subtitles v1:** added — The output adds that the soup should be simmered with a little water.; changed — The output changes the fish quantity from 500 grams to three kyats weight. / The output changes bone removal to pulling the flesh off.

## Notes

- Models that answered: gemini-3.5-flash-lite, gemini-flash-latest; 68 requests; 0 not sent because of the token cap.
- Gemini tokens (upper estimate where the answer gave no usage): 43646 of the 250000 cap.
- Lint: `config/lint.json`; Recap counts L9 (reported speech) for both versions; Subtitles count only the on-screen rules (L2, L3, L8, L10), as the app shows them.
- Names and numbers: a Recap script must keep each name and number of its scenes somewhere; a translated line those of its own line.
