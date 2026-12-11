# Transcribe thinking — does asking for less thinking keep the timing?

Transcribe sends the song or the scenes' sound to the first `text.candidates` model with no `thinkingConfig`, so the
model thinks as much as it does by default, while every text request to the same model asks for `text.thinking`
(`minimal` on Gemini 3.5 Flash). Audio requests are the biggest the app sends, and their thinking tokens are paid as
output. This page fixes how the question is answered **before** the run; the run's report is added below it unedited.

## How it is measured

- **Clips:** the on-device speech bench's FLEURS clips (`tools/asr-bench-clips.py`, test split, 25 a language, en /
  zh / ja / ko), joined per language with 1 s of silence into one AAC, each clip a scene — exactly what
  [on-device-asr.md](on-device-asr.md) sends to Gemini.
- **Arms:** the app's `GeminiTranscribeProvider.transcribeScenes` on the first `text.candidates` model, three times per
  language: nothing sent (today), `text.thinking` for that model, and `low`. Same audio, same prompt, same model.
- **Scores:** the Gemini column of the speech bench — the number-free error rate (`AsrScore`: CER for zh / ja / ko,
  WER for en, summed over the language's clips) and the line starts within ±300 ms of the reference onset — and each
  answer's prompt, output and thinking tokens, time and US dollars.
- **Rule:** an arm **holds** when, in every language, its error rate is at most 1 point above the default's and it
  times at most 1 clip fewer. The cheapest arm that holds (output + thinking tokens) is adopted for Transcribe; when
  none holds, Transcribe keeps sending nothing and only the token counting ships.
- **Run:** `AsrBenchLiveTest.thinkingAb` in the Live AI test workflow, suite `asr-bench` (≈ 12 requests, under the
  bench's token cap). The report is `ai/build/asr-bench/thinking.md` in the run's artifact.

## Result

Run [48671648546](https://github.com/Alalkipgen/Auto-Flow/actions/runs/48671648546) (Live AI test, suite `asr-bench`,
2026-12-10, `gemini-3.5-flash`). Its report, unedited:

### Report (unedited)

| Language | Arm | Error rate (number-free) | Starts ±300 ms | Prompt | Output | Thinking | Time | USD |
|---|---|---|---|---|---|---|---|---|
| en | none | 2.8 % | 8 / 25 | 7041 | 2137 | 1701 | 38 s | 0.0197 |
| en | minimal | 4.5 % | 11 / 25 | 7041 | 4770 | 0 | 19 s | 0.0232 |
| en | low | 12.7 % | 14 / 25 | 7041 | 5098 | 0 | 24 s | 0.0244 |
| zh | none | 9.6 % | 8 / 25 | 7933 | 1267 | 1989 | 17 s | 0.0182 |
| zh | minimal | 8.8 % | 12 / 25 | 7933 | 2563 | 0 | 14 s | 0.0156 |
| zh | low | 7.8 % | 7 / 25 | 7933 | 2107 | 0 | 23 s | 0.0139 |
| ja | none | 3.5 % | 2 / 25 | 8904 | 2228 | 2703 | 34 s | 0.0252 |
| ja | minimal | 4.3 % | 0 / 25 | 8904 | 2209 | 0 | 21 s | 0.0150 |
| ja | low | 3.0 % | 3 / 25 | 8904 | 2222 | 0 | 24 s | 0.0150 |
| ko | none | 3.0 % | 12 / 25 | 8989 | 1755 | 2893 | 21 s | 0.0242 |
| ko | minimal | 2.6 % | 1 / 25 | 8989 | 2403 | 0 | 21 s | 0.0158 |
| ko | low | 2.8 % | 0 / 25 | 8989 | 2394 | 0 | 23 s | 0.0157 |

- none: 49540 tokens (thinking 9286), 112 s — the default
- minimal: 44812 tokens (thinking 0), 77 s — does not hold
- low: 44688 tokens (thinking 0), 95 s — does not hold

**Verdict:** keep sending nothing (no arm holds)

**Decision: Transcribe keeps sending no `thinkingConfig`.** Neither arm holds under the rule fixed above: `minimal`
is 1.7 points worse in English (4.5 % against 2.8 %) and times 2 Japanese and 11 Korean lines fewer; `low` is 9.9 points
worse in English and times 12 Korean lines fewer. Both did save tokens (about 10 %) and time, but not at the same
timing, so only the token counting ships. Both arms reported 0 thinking tokens while their answers grew, so a later
model may be worth a fresh run of the same bench.
