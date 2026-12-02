# Elder voice bench — 2026-12-01

N-18a (D-188). Mean read-back CER (lower is better), median pitch and length against the plain take, takes with a new AudioCheck finding. Waveforms: `elder-voice/<voice>.png` (rows = sentences, columns = plain, elder-light, elder-strong).

| Voice | Style | CER | plain CER | pitch | length | new findings | verdict |
|---|---|---|---|---|---|---|---|
| Kore | elder-light | 0.056 | 0.124 | ×0.939 | ×1.084 | 1 | fail: 1 take(s) with a new AudioCheck finding |
| Kore | elder-strong | 0.087 | 0.124 | ×0.889 | ×1.173 | 1 | fail: 1 take(s) with a new AudioCheck finding |
| Thiha | elder-light | 0.057 | 0.022 | ×0.942 | ×1.082 | 0 | fail: CER 0.057 > 0.022 + 0.02 |
| Thiha | elder-strong | 0.018 | 0.022 | ×0.891 | ×1.171 | 0 | pass |
| Nilar | elder-light | 0.066 | 0.097 | ×0.940 | ×1.083 | 0 | pass |
| Nilar | elder-strong | 0.073 | 0.097 | ×0.892 | ×1.172 | 0 | pass |

Plain takes: 15, read back 15; styled takes: 30, read back 30.

**Decision rule (N-18a):** no preset passed on every voice (or fewer than 2 voices were measured) → no N-18b; N-18 stays a spike.

- Gemini tokens (upper estimate where the answer gave no usage): 18481 of the 250000 cap.
