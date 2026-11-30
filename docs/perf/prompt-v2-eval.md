# Prompt v2 eval (P11-8b)

Run 2026-11-30 on `docs/perf/prompt-eval/eval-set.json` (5 transcripts × Recap script, Dubbing and Subtitles translation × v1 / v2, each output audited once for meaning drift). Written by `PromptEvalLiveTest` (Live AI test, suite = prompt-eval).

## Gate (machine checks)

| Check | v1 | v2 | Needed | Result |
|---|---|---|---|---|
| Lint findings, all tasks | 55 | 33 | ≥ 50 % fewer (40 % fewer) | ✗ |
| ID / name / number regressions | — | 3 | 0 | ✗ |
| Meaning-drift findings (15 audited pairs, 0 without a valid audit) | 16 | 11 | v2 ≤ v1 | ✓ |

Compared: 15 v1 / v2 pairs; 0 left out because the token cap was reached.

**Machine gate failed.** `prompts.v2` stays opt-in (Self-test → Preview features): it becomes the default only when this gate passes **and** the owner's blind reading (`prompt-v2-reading.md`) prefers v2 or rates it equal with no more "meaning wrong" marks than v1. Owner reading (2026-11-30): "B is mostly fine" — no per-pair marks; B is v2 in 6 of the 10 pairs (1, 6–10), so the reading leans to v2. The agent's own text reading (not a listening check) found v1 better in 5 pairs, v2 in 3, 2 the same: v2 kept closer to the Recap scenes, but its Dubbing dropped a line (pair 7) and mixed digit forms, punctuation and the word for "I". The gate stays failed on the machine checks; P11-8d (D-161) revised the v2 Dubbing and Subtitles rules and re-ran the eval (`prompt-v2-eval-2.md`).

## Lint findings by task and rule

| Task | Prompt | Lines | L1 | L2 | L3 | L4 | L5 | L6 | L7 | L8 | L9 | L10 | All | Per 100 lines |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| t1 recap | v1 | 4 | 0 | 0 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 1 | 25.00 |
| t1 recap | v2 | 4 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t1 dub | v1 | 8 | 0 | 0 | 0 | 0 | 0 | 4 | 0 | 0 | 0 | 0 | 4 | 50.00 |
| t1 dub | v2 | 8 | 0 | 0 | 0 | 0 | 0 | 4 | 0 | 0 | 0 | 0 | 4 | 50.00 |
| t1 subtitles | v1 | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t1 subtitles | v2 | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t2 recap | v1 | 4 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t2 recap | v2 | 4 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t2 dub | v1 | 8 | 0 | 0 | 0 | 0 | 0 | 8 | 0 | 0 | 0 | 0 | 8 | 100.00 |
| t2 dub | v2 | 8 | 0 | 0 | 0 | 0 | 0 | 5 | 0 | 0 | 0 | 0 | 5 | 62.50 |
| t2 subtitles | v1 | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t2 subtitles | v2 | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t3 recap | v1 | 4 | 0 | 1 | 0 | 3 | 0 | 0 | 0 | 0 | 0 | 0 | 4 | 100.00 |
| t3 recap | v2 | 4 | 0 | 0 | 0 | 4 | 0 | 0 | 0 | 0 | 0 | 0 | 4 | 100.00 |
| t3 dub | v1 | 8 | 0 | 0 | 0 | 8 | 0 | 8 | 0 | 0 | 0 | 0 | 16 | 200.00 |
| t3 dub | v2 | 8 | 0 | 0 | 0 | 5 | 0 | 8 | 0 | 0 | 0 | 0 | 13 | 162.50 |
| t3 subtitles | v1 | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t3 subtitles | v2 | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t4 recap | v1 | 4 | 0 | 0 | 0 | 3 | 0 | 0 | 0 | 0 | 0 | 0 | 3 | 75.00 |
| t4 recap | v2 | 4 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t4 dub | v1 | 8 | 0 | 0 | 0 | 0 | 0 | 5 | 0 | 0 | 0 | 0 | 5 | 62.50 |
| t4 dub | v2 | 8 | 0 | 0 | 0 | 0 | 0 | 4 | 0 | 0 | 0 | 0 | 4 | 50.00 |
| t4 subtitles | v1 | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t4 subtitles | v2 | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t5 recap | v1 | 4 | 0 | 0 | 0 | 4 | 0 | 0 | 0 | 0 | 0 | 0 | 4 | 100.00 |
| t5 recap | v2 | 4 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t5 dub | v1 | 8 | 0 | 0 | 0 | 3 | 0 | 7 | 0 | 0 | 0 | 0 | 10 | 125.00 |
| t5 dub | v2 | 7 | 0 | 0 | 0 | 0 | 0 | 3 | 0 | 0 | 0 | 0 | 3 | 42.86 |
| t5 subtitles | v1 | 7 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |
| t5 subtitles | v2 | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0.00 |

## Preservation, length and drift

| Task | Prompt | IDs missing | Names missing | Numbers missing | Mean length / target | Over target | Added | Dropped | Changed | Error |
|---|---|---|---|---|---|---|---|---|---|---|
| t1 recap | v1 | 0 | 0 | 3 | 0.98 | 1 | 2 | 0 | 0 |  |
| t1 recap | v2 | 0 | 0 | 0 | 0.50 | 0 | 1 | 1 | 0 |  |
| t1 dub | v1 | 0 | 0 | 1 | 1.05 | 4 | 0 | 0 | 0 |  |
| t1 dub | v2 | 0 | 0 | 0 | 1.04 | 4 | 0 | 0 | 0 |  |
| t1 subtitles | v1 | 0 | 0 | 1 | — | 0 | 0 | 0 | 0 |  |
| t1 subtitles | v2 | 0 | 0 | 0 | — | 0 | 0 | 0 | 0 |  |
| t2 recap | v1 | 0 | 0 | 2 | 0.54 | 0 | 1 | 1 | 1 |  |
| t2 recap | v2 | 0 | 0 | 0 | 0.49 | 0 | 0 | 0 | 0 |  |
| t2 dub | v1 | 0 | 0 | 1 | 1.26 | 8 | 0 | 0 | 0 |  |
| t2 dub | v2 | 0 | 0 | 0 | 1.14 | 5 | 0 | 0 | 0 |  |
| t2 subtitles | v1 | 0 | 0 | 0 | — | 0 | 0 | 0 | 0 |  |
| t2 subtitles | v2 | 0 | 0 | 0 | — | 0 | 0 | 0 | 0 |  |
| t3 recap | v1 | 0 | 0 | 5 | 0.54 | 0 | 0 | 0 | 0 |  |
| t3 recap | v2 | 0 | 0 | 1 | 0.57 | 0 | 0 | 0 | 1 |  |
| t3 dub | v1 | 0 | 0 | 0 | 1.32 | 8 | 1 | 0 | 0 |  |
| t3 dub | v2 | 0 | 0 | 1 | 1.22 | 8 | 0 | 0 | 0 |  |
| t3 subtitles | v1 | 0 | 0 | 2 | — | 0 | 0 | 0 | 0 |  |
| t3 subtitles | v2 | 0 | 0 | 1 | — | 0 | 1 | 0 | 0 |  |
| t4 recap | v1 | 0 | 0 | 3 | 0.62 | 0 | 1 | 0 | 0 |  |
| t4 recap | v2 | 0 | 0 | 0 | 0.41 | 0 | 2 | 0 | 0 |  |
| t4 dub | v1 | 0 | 0 | 1 | 1.14 | 5 | 0 | 0 | 0 |  |
| t4 dub | v2 | 0 | 0 | 0 | 1.09 | 4 | 0 | 1 | 1 |  |
| t4 subtitles | v1 | 0 | 0 | 1 | — | 0 | 0 | 0 | 0 |  |
| t4 subtitles | v2 | 0 | 0 | 1 | — | 0 | 0 | 0 | 0 |  |
| t5 recap | v1 | 0 | 0 | 5 | 0.52 | 0 | 2 | 1 | 2 |  |
| t5 recap | v2 | 0 | 0 | 0 | 0.49 | 0 | 1 | 0 | 0 |  |
| t5 dub | v1 | 0 | 0 | 3 | 1.24 | 7 | 0 | 1 | 1 |  |
| t5 dub | v2 | 1 | 0 | 1 | 1.04 | 3 | 0 | 2 | 0 |  |
| t5 subtitles | v1 | 1 | 0 | 2 | — | 0 | 0 | 1 | 1 |  |
| t5 subtitles | v2 | 0 | 0 | 0 | — | 0 | 0 | 0 | 0 |  |

## Regressions (kept by v1, lost by v2)

- t3 dub number:1@l2
- t4 subtitles number:1987@l2
- t5 dub id:l4

## Drift findings

- **t1 recap v1:** added — The text adds that keeping the lighthouse light on is their duty regardless of the storm. / The text adds that Aung praised Mira's courage.
- **t1 recap v2:** added — The output adds that the fishermen arrived at the harbor.; dropped — The output omits that the lamp is lit at 9 o'clock every night.
- **t2 recap v1:** added — The narrator adds commentary and conversational particles throughout the scenes.; dropped — The source states gate 6 is open and one more remains, which is omitted in the output.; changed — The output changes the phrasing of the final scene to a question instead of a statement.
- **t3 recap v2:** changed — The output refers to bees as hornets or bumblebees (ပိတုန်း) instead of honeybees (ပျား).
- **t3 dub v1:** added — The output adds that the dance is a performance in line 6.
- **t3 subtitles v2:** added — The output adds that they normally live in one main hive in summer.
- **t4 recap v1:** added — The output states the watch is made of gold while the source does not mention its material.
- **t4 recap v2:** added — Daw Khin said that the watch was in room 204 at 10:15 / It was a gold watch
- **t4 dub v2:** dropped — Inspector; changed — Daw Khin asked who owned the key that night instead of who had the key.
- **t5 recap v1:** added — Grandma Nu starts by preparing fish paste alongside two stalks of lemongrass to make Mohinga. / Serve it hot with noodles, egg, and assorted fritters.; dropped — Grandma Nu says this is how her mother made it.; changed — The soup is simmered for over forty minutes instead of exactly forty-five minutes. / Grandma Nu says this is how my mother made it instead of how her mother made it.
- **t5 recap v2:** added — Grandma Nu is explicitly mentioned as the one giving instructions in every step.
- **t5 dub v1:** dropped — take out the bones; changed — instead of taking out the bones, the output says to mash the fish until fine
- **t5 dub v2:** dropped — Grandma Nu always starts with 2 stalks of lemongrass. / Toast the rice flour until it smells like nuts.
- **t5 subtitles v1:** dropped — Toast the rice flour until it smells like nuts.; changed — The output changes the egg to a generic egg or multiple eggs with toppings and modifies who originally made the recipe from the mother to Grandma Nu according to the last line.

## Notes

- Models that answered: gemini-3.5-flash, gemini-3.5-flash-lite, gemini-flash-latest; 66 requests; 0 not sent because of the token cap.
- Gemini tokens (upper estimate where the answer gave no usage): 52215 of the 250000 cap.
- Lint: `config/lint.json`; Recap counts L9 (reported speech) for both versions; Subtitles count only the on-screen rules (L2, L3, L8, L10), as the app shows them.
- Names and numbers: a Recap script must keep each name and number of its scenes somewhere; a translated line those of its own line.
