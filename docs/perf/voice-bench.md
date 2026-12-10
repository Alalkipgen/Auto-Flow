# Voice Bench — 2026-11-30

Next-level §6.6 (P11-4). Mean read-back CER per voice and speed (lower is better); ⚠ n = takes with AudioCheck findings. Waveforms: `voice-bench/<voice>.png` (rows = sentences, columns = speeds).

| Voice | 1.00× | 1.05× | 1.10× | 1.15× | 1.20× | 1.25× |
|---|---|---|---|---|---|---|
| Charon | 0.018 ⚠ 1 | 0.018 ⚠ 2 | 0.004 ⚠ 3 | 0.004 ⚠ 3 | 0.011 ⚠ 3 | 0.011 ⚠ 4 |
| Kore | 0.008 | 0.008 | 0.022 ⚠ 1 | 0.022 ⚠ 1 | 0.022 ⚠ 2 | 0.022 ⚠ 2 |
| Puck | 0.010 | 0.010 | 0.010 ⚠ 1 | 0.010 ⚠ 1 | 0.021 ⚠ 1 | 0.021 ⚠ 2 |
| Thiha | 0.008 | 0.008 | 0.008 ⚠ 1 | 0.008 ⚠ 1 | 0.008 ⚠ 2 | 0.008 ⚠ 2 |
| Nilar | 0.018 | 0.018 | 0.018 | 0.018 | 0.028 | 0.028 |

**Decision rule (§6.6):** default Burmese voice = **Kore** (current: Kore); maxVoiceSpeed = **1.00×** (per voice: Charon 1.00×, Kore 1.05×, Puck 1.05×, Thiha 1.05×, Nilar 1.25×); maxVideoSlow = **0.8**.

- Scored again from Live AI test run 46412442037: AudioCheck measured on the run's takes, CER from its read-back.
- Puck sentence 2: no take (RateLimited).
- Puck sentence 4: no take (RateLimited).
- Puck sentence 5: no take (RateLimited).
- Zephyr sentence 1: no take (RateLimited).
- Zephyr sentence 2: no take (RateLimited).
- Zephyr sentence 3: no take (RateLimited).
- Zephyr sentence 4: no take (RateLimited).
- Zephyr sentence 5: no take (RateLimited).
- Fenrir sentence 1: no take (RateLimited).
- Fenrir sentence 2: no take (RateLimited).
- Fenrir sentence 3: no take (RateLimited).
- Fenrir sentence 4: no take (RateLimited).
- Fenrir sentence 5: no take (RateLimited).
- Aoede sentence 1: no take (RateLimited).
- Aoede sentence 2: no take (RateLimited).
- Aoede sentence 3: no take (RateLimited).
- Aoede sentence 4: no take (RateLimited).
- Aoede sentence 5: no take (RateLimited).

## Voice speed limits

Written into `config/tools.json` `voiceSpeedLimits` (owner decision 2026-12-10), used by Dubbing's Faster and
Smart Fit's Speed the voice: Kore, Puck and Thiha **1.05×**, Nilar **1.15×** (one step below 1.20×, where its
read-back error rises from 0.018 to 0.028), Charon **1.00×**. A voice not in the map (Zephyr, Fenrir, Aoede and
any new one) gets `maxVoiceSpeed`, 1.00×, until a run measures it. The speed-up stays `atempo`.

Next runs, spread over days for the free tier's ≈10 TTS requests a day per key: Zephyr, Fenrir and Aoede at
every speed, and Edge's SSML `rate` against `atempo` for Thiha and Nilar.

## Word timing

Live check 2026-12-10 (`WordTimingLiveTest`, the five sentences above): Edge's Thiha and Nilar send a
`WordBoundary` for every space-separated word (37 words). Each syllable's start from pause anchoring
(the same takes without Edge's words) against its start from Edge's words:

| Voice | Sentences | Edge words | Median error | 90th percentile |
|---|---|---|---|---|
| Thiha | 5 | 37 | 67 ms | 295 ms |
| Nilar | 5 | 37 | 90 ms | 250 ms |

Within the ≤ 100 ms median target, so takes without Edge's words (Gemini voices, styled Edge takes) are
timed by their pauses.

## Coverage and use

- Free tier: about 10 Gemini TTS requests a day per key, so Zephyr, Fenrir and Aoede (and three Puck sentences) have no takes. With the lowest voice limit already 1.00×, more voices cannot raise `maxVoiceSpeed`; they could only change the default voice if one reads back below 0.008.
- Written into `config/tools.json` `smartFit` (D-149). Read-back is what a speech-recognition model hears: evidence, not proof.
- Numbers as words gate: [voice-bench/numbers-gate.md](voice-bench/numbers-gate.md) (D-150).
