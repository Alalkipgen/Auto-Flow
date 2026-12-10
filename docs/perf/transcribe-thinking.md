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

Not run yet.
