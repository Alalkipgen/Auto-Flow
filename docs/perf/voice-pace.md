# Voice pace, gate runs, 2026-12-13

Live AI test, suite `voice-pace`, `VoicePaceLiveTest` on Linux. The 25 Voice Bench lines are spoken by each voice and
measured (speech, lead cut). The lines are cut in two halves (1–12 and 13–25); each half in turn teaches the voice its
pace the way the app does (at least 30 s of speech, kept within 3.0–5.0), and every line of the other half is predicted
at that pace and at the old fixed 4.0 syllables a second (`VoicePaceGate`).

**Gate (plan R2): for every voice measured, the median absolute error at the learned pace is smaller than at 4.0.**

## Run 1 ([run 49140804928](https://github.com/Alalkipgen/Auto-Flow/actions/runs/49140804928)): FAIL

The bench stopped each Gemini voice at its first refusal (per-minute and daily free quota).

| Voice | Pace (all lines) | Learned rates | Median error at learned rate | Median error at 4.0 | Lines predicted | Passes |
|---|---|---|---|---|---|---|
| Kore | 3.92 | 3.9 | 495 ms | 456 ms | 2 | no |
| Puck | — | — | — | — | 0 | not measured (refused at line 4) |
| Charon | — | — | — | — | 0 | not measured (refused at line 1) |
| Thiha | 5.55 | 5.0 / 5.0 | 271 ms | 1113 ms | 25 | yes |
| Nilar | 4.55 | 4.8 / 4.4 | 223 ms | 518 ms | 25 | yes |

2/3 measured voices passed. Kore was refused at line 15, so it learned from lines 1–12 only and its result rests on
lines 13 and 14.

## Fix round ([run 49142429702](https://github.com/Alalkipgen/Auto-Flow/actions/runs/49142429702) and [run 49143306712](https://github.com/Alalkipgen/Auto-Flow/actions/runs/49143306712))

The fix is in the bench only: a refused line waits up to 90 s and is tried up to 3 times, then goes on to the second
Gemini key; the app's code is unchanged.

- Run 49142429702 is void: both keys were at Gemini's daily TTS limit (Kore lines 1–12 spoken, then "retry in
  50 909 s"), and a bench bug stopped the Edge voices with them ("0/0 measured"). The bug was fixed in the next run.
- Run 49143306712: Gemini refused from Kore's line 2 on both keys (daily limit), so Kore, Puck and Charon are not
  measured. The Edge voices give the same takes as run 1.

| Voice | Pace (all lines) | Learned rates | Median error at learned rate | Median error at 4.0 | Lines predicted | Passes |
|---|---|---|---|---|---|---|
| Kore | — | — | — | — | 0 | not measured (daily limit) |
| Puck | — | — | — | — | 0 | not asked (daily limit) |
| Charon | — | — | — | — | 0 | not asked (daily limit) |
| Thiha | 5.55 | 5.0 / 5.0 | 271 ms | 1113 ms | 25 | yes |
| Nilar | 4.55 | 4.8 / 4.4 | 223 ms | 518 ms | 25 | yes |

**Fix round: 2/2 measured voices pass. The Gemini voices are not measured: the free tier gives a few TTS lines a key a
day, fewer than one voice needs.**

## What it means

- Edge voices: Thiha speaks 5.55 syllables a second, so at 4.0 its scripts were about 28 % short of the scene; the
  learned 5.0 (the top of the range) cuts the median error from 1113 ms to 271 ms. Nilar: 518 ms to 223 ms.
- Kore measured 3.92 in run 1 and 4.10 over lines 1–12 in the void run: its pace is within 0.1 of 4.0, so the learned
  pace changes its budgets by under 3 % either way. The run 1 miss (495 ms against 456 ms) is on 2 lines.
- Puck and Charon have no measurement in any run.
