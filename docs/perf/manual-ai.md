# Manual AI path — N-14a spike (2026-12-01)

**Question** (spec §10, N-14): can a text stage take its answer from any chatbot by copy and paste, checked exactly
like an API answer (§6.7), with no WebView and no automation of chatbot sites (D-137)?

**Answer: yes, for every text stage; not for stages that send sound or pictures.** All text stages ask through one
interface, `TextProvider.json(prompt, schema, system)`, and already pass `AiResult.Deferred` up to their screen (the
pattern of the manual image path, D-14). A `ManualTextProvider` behind that interface needs no change in any stage.
Evidence: `ManualTextProviderTest` (4 tests, fakes only), `ChatboxProviderTest` 13 / 13 unchanged.

## How the spike works (`ai/manual/ManualTextProvider.kt`, not wired into the app yet)

- The request to copy is the system text, the prompt and the JSON Schema note — the same words the Chatbox wire sends
  (`ChatCompletionsWire.SCHEMA_NOTE`, now one shared constant).
- No answer yet → the request goes on the `ManualDesk` and the stage gets `Deferred`.
- A paste is kept only when it is one JSON value: as is, inside a ```json fence, or with talk around it (the Chatbox
  wire's own reader, `jsonIn`). Anything else is "not JSON" and nothing is saved.
- Pasted answers are kept for the app session, not used up: running a step again replays it from its first request.
  `forget` clears them.

## Text stages

| Stage (screen) | Class | Requests in one run | Checks on the answer | Today, on `Deferred` |
|---|---|---|---|---|
| Recap script (Story) | `RecapScriptGenerator` | 1, or 1 per part for a long recap (each part carries the texts before it) | scene numbers, each once (D-133); one more round with the problem | the job pauses with the instruction (`RecapModel`) |
| Story outline from beats (Watch Mode) | `StoryOutlinePass` | 1 | its own | the job pauses (`RecapModel`) |
| Subtitles and Dubbing translation, MV captions | `SubtitleTranslator` | 1 per batch + ≤ 2 repair rounds (`IdRepair`, §6.7) | ids, text, length, other script (L2) | the batch stops with the instruction (`SubtitleTranslateJob`, `MvCaptions`) |
| Dub audit | `DubAuditor` | 1 + ≤ 2 rounds (`IdRepair`) | §6.7 | the error is shown (`DubAuditModel`) |
| Lint fixes | `LintFixer` | 1 + ≤ 2 rounds (`IdRepair`) | §6.7 | the error is shown (`LintFixes`) |
| Lexicon suggestions | `LexiconSuggester` | 1 + ≤ 2 rounds (`IdRepair`) | §6.7 | the error is shown (`LexiconSuggestions`) |
| Dub shorten | `DubShortener` | 1 | its own | a notice (`DubShortenModel`) |
| Music Video analysis, storyboard, scene language | `StoryboardGenerator` | 1 each, one more round with the problem | its own | the message is shown (`StoryboardService`) |

Out of scope — the request carries sound or pictures, which a chatbot paste does not: Transcribe, read-back (P11-3),
the speaker pass (P12-2), the watch ledger (P13), and speech (TTS).

## Findings

1. A stage answered only by pastes ends where it would with an API answer: translation through `IdRepair` and the Recap
   script through its scene-number check both finish with the pasted texts, in order (tests).
2. The prompts are the same for the same input, so a step run again finds its earlier answers (every rerun in the
   tests does).
3. An unusable answer becomes the stage's own repair request on the desk, with its problems in words (for example "id
   c4 has no text. Answer again only for these ids: c4."), so the user sees exactly what was wrong; the usable lines
   are not asked again.
4. In `IdRepair` stages a repair round that waits ends the run with the usable lines kept and the rest left as not done
   — the same as a busy model; the run after the paste fills them in.
5. A step whose last round still fails fails again on the same kept answers, so the UI needs **Clear pasted answers**
   (`forget`).
6. A long recap needs one paste per part, in order, because each part's prompt holds the texts before it; the UI should
   say which part waits.
7. No key, no request, nothing counted against Gemini's daily use; the code is shared `commonMain`, the clipboard is
   the host's (`AiHost.copyToClipboard`), so it is the same on Android, Windows and Linux.

## N-14b (done, D-182)

Shipped behind `labs.manualAi` (off) as planned below; see PLAN N-14 for the files and tests.

**C-5 (Phase 15 F2d, D-198): the flag is deleted** — Settings → AI always shows the service card with **Manual** for
text (with or without Chatbox AI), a saved Manual is used as saved, and the Manual AI dialog is mounted on every screen.
**C-5b (F2e):** every text confirm card (Translate, Write script, Fix flagged lines, Suggest pronunciations, Dub audit, MV
caption translate) also offers Manual AI for that one run (`ai/manual/ManualRun`), whatever Settings says.

The plan was:

Flag `labs.manualAi` (off). With it on, Settings → AI offers **Manual (copy and paste)** as the text service next to
Gemini and Chatbox AI; the step that waits shows a glass card with the request (Copy), a paste field (Check and save:
"not JSON" says so), **Clear pasted answers**, and the step's own button to run again. Tests: the registry's pick, the
card at 360 / 1024 × EN / MY, one fake end-to-end run per platform.
