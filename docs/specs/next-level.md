# Next Level — Phases 11–14

## 1. How agents use this spec

Read in the order in [AGENTS.md](../../AGENTS.md), then work in the §11 order. P11-0 is one docs PR with one commit per part; for later work, one card or a/b part is one PR, keeping changes under ~400 lines where possible. Before coding, restate the card, list files and cite its sections. Record ambiguities and safe non-blocking defaults in [PLAN.md](../PLAN.md). Never wait for phone checks (D-85) or listening (D-136). After coding, update PLAN, run tests and `./gradlew check`, require all six CI jobs green, and use the §12 PR template.

## 2. Owner decisions

The authoritative decision text is [D-136 and D-137](../DECISIONS.md): audio is verified without listening, and independently implemented proven patterns use the existing Glass UI across Android, Windows and Linux.

## 3. "Next Level" = less fixing, fewer restarts, predictable cost — measured by code

| # | Measure | How it is measured (no listening) | First target |
|---|---|---|---|
| M1 | Less fixing | lint findings per 100 lines on the prompt eval set; meaning-drift audit; the owner's blind A/B reading (needed only to make `prompts.v2` the default, P11-8b) | −50 % vs prompt v1; no new error types; the owner prefers v2 or rates it equal |
| M2 | Correct speech | read-back CER; digits / Latin letters left in the effective speech text | ≤ the voice's 1.00× baseline + 2 points; none left when the switches are on |
| M3 | Fewer restarts | kill / restart tests at each job stage (AI part, TTS line, upload, render) | no finished part redone, no data lost |
| M4 | Predictable cost | estimate range vs real `usageMetadata` | inside the range in ≥ 90 % of runs; nothing sent once the budget would be passed (crash limit: §6.10) |
| M5 | Clean audio | AudioCheck on reference renders | true peak ≤ −1.5 dBTP; loudness ± 1 LU of target; no long gaps or cut-offs; dub coverage 100 % |
| M6 | Parity | per-platform tests + layout matrix | every card has Linux, Windows and Android evidence |

---

## 4. Best of three — what we take and how we change it

| Area | Proven recap-app pattern | Proven dubbing-app pattern | Auto Flow version → card |
|---|---|---|---|
| Story brain | scene observer → story architect → scriptwriter → visual director → editor; length targets; category × tone | evidence beats → code validation → repair only invalid; cast IDs; importance 1–5; telling styles | Beat Ledger with an approval gate; code-enforced clip matcher; reuse D-133 / D-135 parts + resume → P13-3…P13-5, P11-8c |
| Burmese narration | foreign-script fix pass; numbers as words; loanwords in Burmese sound | reported speech ("X က … လို့ ပြောတယ်"), no meta talk, varied endings, linked beats | prompt v2 rule pack + BurmeseLint checks the same rules in code; numbers converted by code, not by prompt → P11-5, P11-6, P11-8 |
| Pronunciation | phonetic loanword rules | fixed spellings; phonetic dictionary | boundary-correct Lexicon + AI suggestions the user confirms → P11-1, P11-7 |
| Timing / fit | natural-speed range 0.75–1.35× for the picture | retime the picture to the narration; never cut meaning | Smart Fit prefers picture choices (EXTEND, NEXT_RANGE, SLOW_VIDEO, FREEZE — all exist), voice SPEED last within the bench limit → P11-4 |
| Transcription | adaptive silence floor (p20 + 2.5 dB), multi-clip markers, source-language pin | verbatim JSON; SRT; OCR | existing chunked Gemini transcription + adaptive mode + markers → P11-9, P11-10 |
| Dubbing | — | speaker + gender pass, context memory, pronoun rules, auditor; padding and leak check | speaker pills, a voice per speaker, pronoun-pair check, coverage check → Phase 12 |
| AI sees the video | low-res proxy (288–480 px, 0.5–1 fps) | File API resumable upload | proxy + File API + `videoMetadata` offsets + LOW resolution + cost range / budget + delete after use → Phase 13 |
| Free path | copy-paste prompt "[Part N]" | manual ChatGPT / Gemini copy-paste | Manual AI path with the same validation, no WebView → N-14 |
| Editor and trust | — | — | keep: layers, masks, live preview, Exact Frame, MV lyrics-first, approval gates, cost preview, resumable jobs, secure keys, immutable artifacts, CI with fakes |
| Only in Auto Flow | — | — | check without listening: AudioCheck, read-back, Voice Bench, lint, quality preflight → P11-2…P11-4, P11-12 |

Never taken: key rotation, consumer-AI WebView automation, unofficial TikTok / YouTube endpoints, mirror / zoom / fragment evasion, plain-text keys, ads / licence / device binding.

---

## 5. Rules for every PR in Phases 11–14 (in addition to AGENTS.md)

- **R1 Glass UI only.** Existing components: `GlassButton`, `GlassCard`, `GlassPill`, `GlassFilterChip`, `GlassSegmented`, `GlassCollapsible`, `GlassDialog`, `GlassSwitchRow`, `GlassSettingsRow`, `GlassRowValue`, `GlassProgress`, `GlassInfoButton` + `InfoParagraph`, `SectionCard(info = …)`. New UI = cards, chips and dialogs inside existing Studio v2 steps; no new screen when a card works; rules behind one ⓘ (D-128, D-130), no explanatory paragraphs. Wide window = options left / preview right; phone = preview on top. No new features on Classic screens.
- **R2 Strings and layout.** Every new string in `ui/i18n/UiStrings.kt` with EN + MY (UI-LANGUAGE.md contract); reuse existing wording (`စစ်ဆေးရန် {n}`, `အသံထွက် အဘိဓာန်`, `မထုတ်ခင် စစ်ဆေးချက်`); test tags English; layout matrix 360 / 412 / 840 / 1024 dp × font 1.0 / 1.3 / 2.0 × EN / MY with `textFitProblems(strict = true)`.
- **R3 Three platforms in one PR.** Shared code in `commonMain`; `expect/actual` only in `:media` / `:platform`; app paths via `AppDirs`; all 6 CI jobs green (check, desktop-smoke, desktop-playback on Linux; windows, windows-installer; android). The PR carries the parity table (§12). No Android-only or desktop-only feature leaves Labs.
- **R4 No listening (D-136).** Audio-changing PRs attach AudioCheck or bench evidence; never write "listened" or "sounds good". Owner checks are visual and optional (D-85).
- **R5 Warn → Preview → Apply.** Automatic text changes are suggestions with a before / after preview; nothing is applied silently; AI fixes only flagged lines, with approval. Lint never blocks a workflow.
- **R6 Original text is never overwritten.** Display text (`text`, `textMy`) stays; speech goes through the effective speech text (`speakMy` / `spokenMy` → Lexicon → numbers) and its hash; user overrides win; captions keep digits.
- **R7 Confirmed vs suggested.** AI-made names, spellings, speakers, genders and cast facts stay `suggested` until the user confirms; only confirmed facts are sent as locked context; memory is project-scoped.
- **R8 AI hygiene.** Calls only via `:ai` with a Fake provider; JSON validated in code, repair only invalid IDs (≤ 2 rounds), the rest shown to the user (§6.7); prompts versioned in `docs/prompts/` with golden tests; live runs only via `-PliveAi` / `live-ai.yml`; cost as a range + approval before paid or large requests; nothing sent once the budget would be passed (§6.10); model names, limits and prices only in `config/models.json`.
- **R9 Reuse first — these exist; extend, do not rebuild:**
  - speech text: `core/recap/Lexicon.kt` (effective text, spoken hash, stale takes), `core/dubbing/DubRules.kt` (`spokenMy`)
  - script validation, parts, resume: `ai/recap/RecapScriptGenerator.kt` (D-133, D-135)
  - transcription: `ui/subtitles/VideoTranscriber.kt`, `core/subtitles/MediaChunks.kt`, MEDIA_TRANSCRIBE jobs (D-80)
  - text helpers: `core/text/BurmeseSyllables.kt`; the Zawgyi check in `core/subtitles/SrtImport.kt`
  - audio: `media/audio/AudioFilters.kt` (`silencedetect`, `loudnormMeasure`, `TRUE_PEAK_DB`), `CleanAudio.kt`, `SilenceTrim.kt`, `DubMixer.kt`; the selected-take waveform
  - fit: `core/recap/SmartFit.kt` (`FitChoice`, `SmartFitConfig`), DubFit
  - jobs: `AiJobStore`, `AiJobRunner`, `RpmPacer`, the WorkManager runner
  - data: `SubtitleCue.speaker` (reserved), `core/prompt/CharacterBible.kt`
  - checks: `core/recap/PreflightCheck.kt` + Preflight navigation (Q-33)
  - live tests: `.github/workflows/live-ai.yml`, `GeminiLiveTest`, `-PliveAi`
- **R10 Status words.** IMPLEMENTED · AUTOMATION_VERIFIED · PHONE_PENDING · OWNER_PC_PENDING. CI green is never written as phone acceptance; never wait for a phone test (D-85).
- **R11 Flags and data.** New features behind `quality.*` / `labs.*` in `config/features.json` (toggle in Self-test → Preview features, D-41); a flag defaults on only when its gate passes. New persisted fields are optional with defaults; no schema migration without a DECISIONS plan; artifacts stay immutable.
- **R12 Competitor material is reference only** (ideas, parameter ranges). Write our own prompts, rules and word lists; copy nothing verbatim. Test fixtures are synthetic, written by us or freely licensed — no copyrighted media in the repo.

---

## 6. Shared contracts

### 6.1 Lexicon matching (P11-1)

Fixes the confirmed audit finding: entry `Ann → အန်` turns `Anna met Ann.` into `အန်a met အန်.`

- Scan left to right. At each position try entries longest `written` first; on a match append `spoken`, jump past the match and never re-scan inserted text (`A → AB` cannot loop).
- **Latin entry** (`written` contains A–Z, a–z or 0–9): the character before and the character after the match must not be a Latin letter or digit. `Ann` matches in `Ann.` and `Ann's`, never in `Anna`. Case handling stays exactly as today.
- **Myanmar entry:** the match must start and end on a syllable boundary from `BurmeseSyllables` — never inside a syllable. Burmese has no spaces; syllable boundaries are the safe form of "whole word".
- **Mixed entry:** the Latin rule on a Latin edge, the syllable rule on a Myanmar edge.
- Optional entry field `inside: Boolean? = null` (no migration). `true` = the old anywhere-match for that entry only; `false` = the boundary rules above; `null` = an entry saved before P11-1 and not yet reviewed, matched like `false`. New or edited entries are saved with `true` or `false`. Library → Pronunciation shows the field as the switch "Also inside words".
- Never silent: the boundary rules fix older entries too, so an entry with `inside = null` whose matches in the open project differ from the old anywhere-match (computed at read time, not stored) shows a "Matches changed" mark beside its switch, with Keep whole words (saves `false`); turning the switch on saves `true`. Either choice removes the mark.
- The change flows through the existing spoken hash: affected takes show ⚠ Stale ("Lexicon changed", as in studio-v2); nothing is re-voiced automatically.
- Tests: `Ann` / `Anna` / `Ann's` / `Ann.`; Myanmar punctuation `၊ ။`; syllable boundaries; longest match; non-recursion; `inside = true`; `inside = null` matches like `false` and is marked only when its matches differ; every existing `LexiconTest` case kept or rewritten with a one-line reason.

### 6.2 Speech numbers (P11-5)

- `core/text/MyNumberWords` (pure Kotlin): integers 0 … 9,999,999. Digits သုည တစ် နှစ် သုံး လေး ငါး ခြောက် ခုနစ် ရှစ် ကိုး; places ဆယ် ရာ ထောင် သောင်း သိန်း သန်း; ဆယ် / ရာ / ထောင် take the creaky tone (ဆယ့် / ရာ့ / ထောင့်) when more digits follow; 10–19 are read without a leading တစ်. Decimal = ဒသမ, then the digits one by one. Myanmar digits ၀–၉ count as digits.
- `NumberSpeech` classifies every number token:
  - **SAFE** → converted in the speech text: plain integers (`,` separators allowed), decimals, `%`, a number followed by a unit or counter word from `config/speech.json` (ကျပ်, ခုနှစ်, နှစ်, ရက်, လ, ယောက်, ခု, မိနစ်, စက္ကန့်, နာရီ …), currency symbols mapped in the same file ($ → ဒေါ်လာ).
  - **AMBIGUOUS** → suggestion chip only: `1/2`, `2-1`, `10:30`, ranges like `5-10`, numbers ≥ 10,000,000, a leading `0`, and dates — `30/11/2026`, `2026-11-30`, `30.11.2026` (a valid day and month with a four-digit year; matched before the SKIP version rule, so a dotted date is not skipped). A year followed by ခုနှစ် stays SAFE.
  - **SKIP** → never touched: URLs, e-mails, `#tags`, `@names`, versions with two or more dots, IDs mixing letters and digits (`A12`, `X-2000`), phone numbers (≥ 7 digits starting with `0`, `+` or `09`).
- Fixtures: tests read `core/src/commonTest/resources/numbers/my-words.tsv`; the owner may correct any row.

| Written | Spoken |
|---|---|
| 10 · 15 · 25 | ဆယ် · ဆယ့်ငါး · နှစ်ဆယ့်ငါး |
| 105 | တစ်ရာ့ငါး |
| 1,500 | တစ်ထောင့်ငါးရာ |
| 2025 · ၂၀၂၅ | နှစ်ထောင့်နှစ်ဆယ့်ငါး |
| 15,000 | တစ်သောင်းငါးထောင် |
| 250,000 | နှစ်သိန်းငါးသောင်း |
| 3,000,000 | သုံးသန်း |
| 3.5 | သုံးဒသမငါး |
| 10% | ဆယ်ရာခိုင်နှုန်း |
| ၅၀၀ ကျပ် | ငါးရာကျပ် |
| v3.5.1 · 09-123456789 · A12 | unchanged (SKIP) |
| 1/2 · 10:30 · 2-1 | unchanged + suggestion (AMBIGUOUS) |
| 30/11/2026 · 2026-11-30 · 30.11.2026 | unchanged + suggestion (AMBIGUOUS, date) |

- Effective speech text order: user override (`speakMy` / `spokenMy`) wins → Lexicon → numbers → hash. Lexicon runs first so entries containing digits (e.g. `COVID-19`) win.
- Captions, subtitles, history and saved scripts keep the digits.

### 6.3 Burmese lint (P11-6)

`core/text/BurmeseLint` (pure). Input: lines (id, display text, effective speech text, slot length when known). Output: findings (lineId, rule, span, message key, optional suggestion, fix kind NONE / DETERMINISTIC / AI). Word lists and limits live in `config/lint.json`. Severity is info or warn only — lint never blocks (R5).

| Rule | Finds | Checks | Fix |
|---|---|---|---|
| L1 Latin | A–Z / a–z left in the speech text after Lexicon | speech | add a pronunciation · ✨ suggest (P11-7) |
| L2 Other script | Han, kana, Hangul, Thai, Cyrillic, Devanagari … | display + speech | ✨ fix |
| L3 Zawgyi | likely Zawgyi (reuse the SRT check) | display | warn only |
| L4 Same ending | the same sentence ending in ≥ 3 lines in a row (တယ်, ပါတယ်, ခဲ့တယ်, ခဲ့ပါတယ်, သည်, ပါသည်, မယ်, ပါမယ်, ပြီ …) | display | ✨ fix |
| L5 Meta talk | ပြထားပါတယ်, မြင်ရပါတယ်, ဗီဒီယိုထဲမှာ, ဒီဗီဒီယိုမှာ … | display | ✨ fix |
| L6 Too long | syllables ÷ slot seconds > `lint.maxSyllablesPerSecond` (4.0) | speech | ✨ shorten (existing Shorten flow) |
| L7 Number | an AMBIGUOUS number left in the speech text (numbers-as-words on) | speech | suggestion chip (P11-5) |
| L8 Repeat | empty line, or the same text as the line before | display | warn only |
| L9 Quote | direct-quote marks in narration when the style is reported speech | display | ✨ fix |
| L10 Formatting | Markdown or stray symbols (`*`, `#`, `_`, `[`, `]`) | display + speech | DETERMINISTIC strip |
| L11 Pronoun pair | a speaker → listener pair switching register (Phase 12) | display | ✨ fix |

### 6.4 AudioCheck (P11-2)

- Input: an audio file (take, dub line, voice mix, export) + optional intended speech text + optional slot length. Output: `AudioCheckResult`, cached by artifact hash under the project's `.cache/audio-check/` (derived and recomputable; artifacts stay immutable).
- Measured with the ffmpeg already used on all three platforms (CleanAudio, two-pass loudness) plus pure-Kotlin parsers:
  - duration; leading and trailing silence; longest inner pause (`silencedetect`; adaptive threshold after P11-9);
  - integrated loudness (LUFS), true peak (dBTP), LRA (existing `loudnormMeasure` JSON);
  - clipping = runs of ≥ 3 consecutive samples at |x| ≥ 0.999 (PCM scan in Kotlin from a mono s16le decode);
  - speech rate = `BurmeseSyllables` count of the intended speech ÷ (duration − silences);
  - fit = duration + the existing 0.4 s tail vs slot (the Smart Fit / DubFit numbers).
- Findings (thresholds in `config/audio-check.json`):

| Finding | Default rule |
|---|---|
| QUIETER / LOUDER | a take differs > 3 LU from the project's median take; an export is outside the `AudioFilters` target ± 1 LU |
| PEAK | true peak > −1.0 dBTP |
| CLIPPING | ≥ 1 clipped run |
| LONG_PAUSE | inner pause > 1.2 s |
| LEAD / TAIL | leading > 0.6 s · trailing > 1.0 s |
| CUT_OFF | trailing silence < 60 ms with signal in the last frame, or speech rate > `maxRate` |
| FAST / SLOW | speech rate outside 2.0–7.0 syllables / s |
| NO_FIT | longer than its slot (same numbers as today's fit check) |

These starting values are hypotheses; the Voice Bench (§6.6) calibrates them. No universal constants.

### 6.5 Read-back (P11-3)

- Transcribe generated speech with the existing transcription provider, language pinned to Burmese. Batch up to `readBack.clipsPerRequest` (default 10) clips per request, each wrapped in `--- START OF CLIP n ---` … `--- END OF CLIP n ---`; the answer `{"clips":[{"n":1,"text":"…"}]}` is validated by the shared helper (§6.7): every n once, repair only missing ones.
- Compare after normalising both sides: Unicode NFC; strip spaces, punctuation and zero-width characters; Myanmar digits → ASCII; numbers → words with the §6.2 converter; Lexicon applied to the intended text. CER on Burmese syllables (Levenshtein); diff = missing / extra / changed syllables.
- Findings: DIFF (CER > 0.10), BAD (CER > 0.25); per-voice baselines come from the bench.
- Cost: an estimate + approval card before each run; results cached by take hash; never automatic.
- Read-back measures what a speech-recognition model hears: evidence, not proof. Docs and UI say so in one ⓘ line.

### 6.6 Voice Bench — replaces listening in S5, S7, S8, S9 (P11-4)

- **Text:** five fixed Burmese sentences written by us in `docs/perf/voice-bench/sentences.my.txt` (a name, numbers, one long sentence, a question, a loanword).
- **Voices:** the Burmese-capable Gemini TTS voices the app offers (from `config/models.json` / the voice picker) + Edge Thiha and Nilar.
- **Speeds:** 1.00 / 1.05 / 1.10 / 1.15 / 1.20 / 1.25× made locally with the same `atempo` code Smart Fit uses — no extra TTS requests.
- **Each take:** AudioCheck + read-back CER + waveform PNG. Optional, CI only: a speech-quality predictor (e.g. DNSMOS ONNX) — a tool dependency with a DECISIONS line, never shipped in the app.
- **Run:** `live-ai.yml` gets a `suite` input (gemini · voice-bench · lyric-timing · prompt-eval · speaker-bench · watch-bench) and a longer timeout for benches; it uses the existing `GEMINI_API_KEY` secret and uploads the report as an artifact. An agent can start it by pushing a change to `.github/live-ai-run.txt` (the workflow’s existing push trigger; the file is created on first use). Locally: `./gradlew :ai:desktopTest -PliveAi=true --tests '*VoiceBenchLiveTest*'`. Requests are paced with `RpmPacer`.
- **Output:** `docs/perf/voice-bench.md` (voice × speed table) + CSV + PNGs.
- **Decision rule** (P11-4b writes the numbers into config with a DECISIONS line):
  - default Burmese voice = the lowest mean CER at 1.00× (tie → the current default);
  - `maxVoiceSpeed` (Recap: a new `smartFit` section in `config/tools.json`, read via `ToolsConfig`; Dubbing: `dubbing.maxVoiceSpeed` in `config/tools.json`) = the highest speed whose CER ≤ CER(1.00×) + 0.02 with no new AudioCheck findings, capped at 1.25×;
  - `maxVideoSlow` = 0.8 — a picture change, judged by eye; inside the proven 0.75–1.35× natural-speed range (§4) and S8's own 0.9 / 0.8 test points;
  - until the bench numbers land, today's values stay: Recap `SmartFitConfig` code defaults (`maxVoiceSpeed = 1.0f`, `maxVideoSlow = 1.0f`, `silenceGapMs = 350`); Dubbing `dubbing.maxVoiceSpeed = 1.0` (no silent change).
- **S7 (lyric timing):** compare ✨ Suggest timings with a song that ships with a time-synced lyric file under a free licence → per-line error against S7's existing threshold. No such song → S7 stays open; it blocks nothing.

### 6.7 Shared AI validate / repair (P11-10)

- Extract the scene-number validation of `RecapScriptGenerator` (D-133) into one helper: every expected ID exactly once, no unknown or duplicate IDs, no blank text, no L2 foreign script (joins when P11-6a lands; the helper accepts extra line checks), lengths within bounds.
- Repair asks again only for invalid IDs, at most 2 rounds; anything still invalid is shown to the user — never dropped, never invented.
- Multi-clip audio requests use the §6.5 markers.
- Refusals: `blockReason` / `finishReason` → one plain EN / MY notice; finished parts kept; choices "Skip this part" / "Edit the text and try again".
- Users: Dubbing translation, Subtitles translation, read-back, lint fixes (P11-6b), speaker pass (P12-2), beat ledger (P13-3). Recap behaviour stays byte-identical (tests prove it).

### 6.8 Story memory and speakers (P11-11, Phase 12)

- `CharacterBible` gains optional fields: `castId` (P001…), `gender` (MALE / FEMALE / UNKNOWN), `ageGroup` (CHILD / ADULT / ELDER / UNKNOWN), `relationsMy`, a locked `nameMy`, `confirmed` (false for AI-made entries, true for user-made).
- Project-scoped. Only confirmed facts go into prompts as locked context; suggested facts go as hints marked unconfirmed.
- Dubbing `Speaker`: `id` (S1…), `nameMy`, `gender`, `ageGroup`, `voiceId?`, `castId?`, `confirmed`; `SubtitleCue.speaker` = speaker id; optional `speakerConfidence`.
- Pronoun table (data, `config/pronouns.json`):

| Speaker | "I" polite · close | "you" polite · close |
|---|---|---|
| male | ကျွန်တော် · ငါ | ခင်ဗျား · မင်း |
| female | ကျွန်မ · ငါ | ရှင် · နင် |
| unknown | no pronoun; name or role | no pronoun; name or role |

A speaker → listener pair keeps one register through the project unless the user changes it; elders and strangers default to polite.

### 6.9 Beat ledger and clip matcher (Phase 13)

- Windows of ~55 s with 5 s overlap. Beat = `id` (B001…), `startMs`, `endMs` (absolute), `type` (DIALOGUE / VISUAL / MIXED), `visualMy` (human-facing), `dialogue` (verbatim, original language), `castIds`, `importance` 1–5.
- Validation: inside its window; start < end; 1–20 s; IDs continuous; > 50 % overlap with the same type = duplicate (dedupe on absolute time); repair only invalid beats (§6.7).
- The ledger is an artifact behind an approval gate in `WorkflowRules`: no script, TTS or render runs on an unapproved ledger.
- Matcher (proven visual-director pattern, enforced by code): each script sentence names its beats; its source range must be within ±15 % of the sentence's estimated speech length (syllables ÷ measured pace), snapped to the nearest shot cut (existing scene detection) within ±0.5 s, and must not overlap a used range unless marked `repeat`; otherwise take the nearest valid range inside the same beats; then Smart Fit.

### 6.10 Cost range and budget (P11-3, Phase 13)

- `CostEstimate` = tokens low–high, requests, upload bytes, time — from `config/models.json` (tokens per frame for the chosen media resolution, audio tokens per second, fps), shown as a range (× 0.8 … × 1.3), never as one exact price.
- When the provider can count tokens before sending, use it to narrow the range. Record the real `usageMetadata` per run; keep a calibration table in `docs/perf/`.
- Settings → AI: an optional budget per run (off by default) and a confirm above `ai.confirmTokensPerRun` (default 300 k). Before each request, the high end of its estimate plus the usage recorded so far is checked; a run that would pass the budget stops before sending and asks.
- Limit: the budget cannot promise exactly-once billing. If the app dies after the provider accepted a request but before the answer was saved, the resumed job sends it again and both may be billed (the provider promises no idempotency; PHONE-QA). Docs and UI never claim more.
- Study example (estimate only): 10 min at 1 fps ≈ 57 k tokens.

---

## 7. Phase 11 — Burmese Quality + Check without listening

### M1 Foundation

**P11-0 `next-level-docs` (a/b/c)** — one docs-only PR, one commit per part.
- a: PLAN.md sections for Phases 11–14 (rules R1–R12 in short form, one line per card linking to the spec); DECISIONS D-136 and D-137 (§2); Open Questions Q-55…Q-60 (§13).
- b: `docs/specs/next-level.md` = §2–§13 of this file.
- c: Reconcile without deleting history. 5C: Edge voices → done (D-86 / D-90); speaker-split dubbing → Phase 12; whole-movie transcription → cross-check D-80 (mark done only if Recap uses that path, else keep open with a note); voice clone, vocal separation, smart reframe, auto caption placement, word karaoke → Phase 14. S5 / S7 / S8 / S9 → "listening parts replaced by P11-4 (D-136)". PHONE-QA rows 6, 7 and 9: audio parts → AudioCheck / bench evidence; visual parts stay. Old CI-failure notes → "history, not a current blocker". ARCHITECTURE: Android renders too; persistent batch jobs (`AiJobStore`, WorkManager).
- Done when: no code changes, links resolve, `./gradlew check` green.

**P11-1 `lexicon-match`** — §6.1 in `core/recap/Lexicon.kt`; optional `inside` field (`null` for older entries); Library → Pronunciation switch "Also inside words" (`GlassSwitchRow`) and the "Matches changed" mark with Keep whole words. Tests: the §6.1 list + stale takes (changed effective text → stale, unchanged → reused) + the mark (only on `null` entries whose matches differ; gone after either choice). Point the Lexicon line of `studio-v2.md` to the §6.1 rules. DECISIONS line (next free D).

**P11-2 `audio-check` (a/b)** — the QA backbone that replaces listening.
- a (`:core` + `:media`): §6.4 metrics, parsers, `config/audio-check.json`. Desktop tests on ffmpeg-generated synthetic audio (tone bursts with gaps, a clipped square wave, a −35 LUFS take, a signal cut mid-burst); Android command-graph tests (as D-135 did).
- b (UI): a `GlassPill` on each Recap take and Dubbing line ("✓" or "⚠ n"); tap → `GlassDialog` with plain-language rows (`GlassRowValue`), the existing waveform and ✨ Read back (P11-3); the Export result gets the mix check. Runs in the background after a take is made, cached by hash.
- Flag `quality.audioCheck` = on (local, free). Done when: chips on all three platforms, layout matrix passes, no audio file changed.

**P11-3 `read-back`** — §6.5 + the §6.10 approval card. Button in the take dialog and "Read back all" on the Voice step; diff view (missing = strikethrough, extra = underline). Tests: fake transcriber, recorded responses, CER / normalisation with Burmese fixtures, marker batching, ID validation. Flag `quality.readBack` = on (every run still asks).

**P11-4 `voice-bench` (a/b)** — §6.6.
- a: `VoiceBenchLiveTest`, the S7 timing bench, the report writer, the `live-ai.yml` `suite` input and artifacts. CI with fakes stays unchanged.
- b: after the first run — a new `smartFit` section in `config/tools.json` read through `ToolsConfig` (Smart Fit `maxVoiceSpeed`, `maxVideoSlow`), `config/tools.json` `dubbing.maxVoiceSpeed`, the default voice lock, a DECISIONS line with the measured table; S5 / S8 / S9 closed as AUTOMATION_VERIFIED when their evidence lands; S7 closes only if its timing benchmark meets the existing threshold.
- Owner action (optional): Actions → Live AI test → Run workflow → suite = voice-bench. An agent with repository access may start it instead.

### M2 Burmese speech and text

**P11-5 `speech-numbers` (a/b)** — §6.2.
- a: `MyNumberWords` + `NumberSpeech` + the fixture file; pure tests only. Early in the §11 order: read-back (P11-3) and the bench use the converter.
- b: plug into the effective speech text for Recap (`speakMy`), Dubbing (`spokenMy`) and Voice & Audio TTS; project switch "Read numbers as words", off by default (opt-in — Q-55); AMBIGUOUS → L7 chips with Preview → Apply. Tests: hashes and stale takes, queued and resumed TTS jobs, user override wins, captions unchanged, Android + desktop.
- Default gate (after b): a Voice Bench run (§6.6) speaks `docs/perf/voice-bench/numbers.my.txt` (written by us: a year, money, a percentage, a decimal, a large number) twice — digits as written, and converted to words — and compares read-back errors on the number spans. New projects get the switch on by default only if the converted text has fewer number errors and no new AudioCheck findings with the default voice; DECISIONS line with the table. Existing projects are never switched on automatically.

**P11-6 `burmese-lint` (a/b)** — §6.3.
- a: `BurmeseLint` + `config/lint.json` + tests (each rule: hit, miss, edge).
- b: chips in Recap Story / script, Dub script and Subtitles translation; filter "Only lines with warnings" (`GlassFilterChip`); Preview → Apply for DETERMINISTIC fixes; "✨ Fix flagged lines" = one ID-locked request for flagged lines only (§6.7), answers come back as suggestions accepted per line. Flag `quality.lint` = on (warn only).

**P11-7 `lexicon-suggest`** — from L1 hits and transcript names: "✨ Suggest pronunciations" (one request, approval) → entries marked `suggested`, used by TTS only after the user confirms. A starter list `config/lexicon-starter.json` written by us (common loanwords and brands), also `suggested` until confirmed. Tests: unconfirmed entries never reach TTS; confirm / reject / edit round trip.

**P11-8 `prompt-v2` (a/b/c)**
- a: a rule pack in our own words for Recap script, Dubbing translation and Subtitles translation; versioned `docs/prompts/*-v2.md`; golden tests; flag `prompts.v2` = off. Rules: one register per project (spoken or written); reported speech ("X က … လို့ ပြောတယ်"); no talk about the video; varied sentence endings; no Latin letters in speech (names via Lexicon / CharacterBible); nothing that is not in the source; one idea per sentence and ≤ `lint.maxSyllablesPerSecond` × slot; beats linked with connectors (ပြီးတော့ / ဒါပေမဲ့ / အဲဒီနောက် / ဒါကြောင့်); numbers stay digits (code converts them for speech).
- b: `PromptEvalLiveTest` (suite = prompt-eval) on five eval transcripts (text fixtures written by us or public domain; no media) → v1 vs v2 outputs, lint counts, ID / name / number preservation, length vs target and a meaning-drift audit (one extra request per output listing facts added, dropped or changed against the source; JSON validated in code) → `docs/perf/prompt-v2-eval.md` + a blind A/B reading sheet for the owner (about 10 paired excerpts in random order; per pair A / B / same, plus a "meaning wrong" mark; reading only, 10–15 min).
- Gate: lint findings fall ≥ 50 % with zero ID / name / number regressions and no more meaning-drift findings than v1 — required but not enough, because the v2 rules tell the model to avoid what lint counts. `prompts.v2` becomes the default only after the owner's reading prefers v2 or rates it equal, with no more "meaning wrong" marks than v1. Until then v1 stays the default and v2 is opt-in (Self-test → Preview features). The reading never blocks other cards (D-85).
- c `script-presets`: prompt modules Category (Movie / Series, Anime, Documentary, Science / History, DIY / Cooking, Mystery) × Tone (Casual, Documentary, Dramatic hook) × Telling (To the point, Medium, Condensed) in the ✨ Write script options (`GlassSegmented` + `GlassFilterChip`); length stays the existing picker (D-129).

### M3 Robustness

**P11-9 `adaptive-silence`** — the proven adaptive floor (§4) as a new `silence` section in `config/tools.json` (`mode`: fixed | adaptive): noise floor = 20th percentile of short-term level + 2.5 dB, clamped −37…−27 dB, min pause 0.65 s, min speech 0.45 s; fallback = today's −40 dB (`AudioFilters.SILENCE_THRESHOLD_DB` in `:media`). First user: transcription chunking (`MediaChunks`). `SilenceTrim` / Smart Fit keep −40 dB until the bench clips show no new AudioCheck findings. Tests: synthetic quiet speech, speech over a music bed, noise; every cut lies inside measured silence.

**P11-10 `ai-validate-repair`** — §6.7. Early in the §11 order: read-back (P11-3) and lint fixes (P11-6b) use the helper.

**P11-11 `story-memory`** — the §6.8 CharacterBible part; Characters card fields in a `GlassCollapsible`; Suggested / Confirmed pills; recap parts and dub chunks get read-only context. Tests: confirmed vs suggested in prompts; old projects load unchanged.

**P11-12 `preflight-quality`** — `PreflightCheck` adds lint counts, AudioCheck findings (takes + mix), read-back status and AMBIGUOUS numbers; each finding opens its line (existing Preflight navigation). Warn only; existing export gates unchanged.

**P11-13 `timing-by-eye` (optional)** — a waveform with speech / silence bars and line markers in MV lyric timing and the Subtitles line editor, from AudioCheck silence data and the existing waveform code, so timing can be checked by eye on phone and desktop.

**Phase 11 exit:** every card IMPLEMENTED + AUTOMATION_VERIFIED; the bench has run once and its numbers are in config; `quality.lint` and `quality.audioCheck` on; `prompts.v2` the default only if its P11-8b gate passed, including the owner's reading; otherwise opt-in.

---

## 8. Phase 12 — Speaker-aware Dubbing (`labs.speakerDub`, off until P12-0 passes)

| Card | What | Done when |
|---|---|---|
| P12-0 `speaker-bench` | live accuracy check (suite = speaker-bench) on 3 clips whose speakers are known without listening: subtitles that name the speaker (`[NAME]`, `NAME:`), or labels the owner adds by watching the picture in the Subtitles editor | speaker ≥ 85 %, gender ≥ 90 %; report in `docs/perf/` |
| P12-1 `speaker-data` | §6.8 `Speaker` registry; `SubtitleCue.speaker`; optional fields only | old projects load unchanged |
| P12-2 `speaker-pass` | AI job: audio chunks + the previous speaker list; "unsure" allowed; §6.7 validation; resumable; cost card; results `suggested` | kill / restart keeps finished chunks |
| P12-3 `speaker-ui` (a/b) | speaker pills on Dub script lines; rename / merge / split / reassign; confirm; the frame at each line start (see who talks); Voice step: a voice per speaker (Gemini voices, Edge Thiha / Nilar; gender default) | layout matrix on all 3 platforms |
| P12-4 `pronoun-rules` | translation gets speaker, listener, gender, relation; §6.8 table; L11 pair check; an auditor pass that only flags meaning drift, pronoun mismatch, Latin, length | fixes only with approval |
| P12-5 `dub-coverage` | every source speech cue has a dub line; no dub overlap > 50 ms; padding start −0.15 s / end +0.25 s (config); original-voice gaps reported when the original is lowered; all findings in Preflight | measured from timelines + AudioCheck, no listening |
| P12-6 `multi-voice-mix` | per-speaker TTS queue (`RpmPacer`, resume per line); `DubMixer` real-ffmpeg tests with 2–3 voices; voices within ± 2 LU of each other | AudioCheck clean on the bench clips |

**Exit:** `labs.speakerDub` default on after P12-0 passes and P12-5 is clean on the bench clips.

---

## 9. Phase 13 — Watch Mode Recap (`labs.watchMode`, off until P13-0 passes)

Flow: source → low-res proxy → upload → **beat ledger (the user approves)** → story → script → clip match → Smart Fit → TTS → render. Nothing after the ledger runs before approval (cost).

| Card | What | Done when |
|---|---|---|
| P13-0 `watch-bench` | live (suite = watch-bench) on one freely licensed film with dialogue (e.g. Blender's *Tears of Steel*, CC BY): proxy → upload → ledger; measured tokens vs estimate; ledger vs subtitle-only beats (owner may read a blind A/B; optional) | ≤ 60 k tokens per 10-min part at 1 fps LOW; the estimate range holds; phone upload = PHONE_PENDING (non-blocking) |
| P13-1 `watch-proxy` | `:media` proxy: ≤ 360p, 1 fps (0.5 option), low bitrate, mono 16 kHz audio; size estimate; cached by source hash | same graph on Android, Windows, Linux |
| P13-2 `gemini-files` | `:ai` File API client: resumable upload, wait until ACTIVE, delete after the run, re-upload after the 48 h expiry; `videoMetadata` start / end offsets + fps; media resolution from config; Fake provider + recorded tests | an interrupted upload resumes |
| P13-3 `beat-ledger` (a/b) | §6.9 ledger job (resumable per window) + Story step card "Beats" (`GlassCollapsible`: edit, delete, merge, importance, approve) + the `WorkflowRules` gate | no script on an unapproved ledger |
| P13-4 `story-script` | story summary (time anchors, title, skip list) → script (prompt v2 + presets + length target) reusing `RecapScriptGenerator` parts / resume; sentences carry `beatIds` | parts resume after a kill |
| P13-5 `clip-matcher` | §6.9 matcher in `:core`; used ranges; explicit repeats; → blocks → Smart Fit | property tests: no overlaps, ±15 %, cut snapping |
| P13-6 `watch-confirm` | confirm card: proxy and upload size, token range, requests, time, the upload notice (Appendix A); budget check; Settings → AI budget | §6.10 enforced in `:core` |
| P13-7 `watch-quick` | Quick Recap wizard option "Watch the video" with the same gates | one automated end-to-end run with fakes per platform |

**Exit:** `labs.watchMode` default on after P13-0 and P13-7 pass. P13-0 may run any time after P11-4 (same live workflow).

---

## 10. Phase 14 — Labs, and Track S — Stable 1.0

**Labs:** each item = a spike report in `docs/perf/` → a `labs.*` flag → UI. One approach on all three platforms, or it stays in Labs.

| ID | Item | Parity / no-listening note |
|---|---|---|
| N-9 | burned-in subtitles → cues (OCR on the bottom ~32 %, dedupe) | Gemini vision first (same on all 3); an on-device engine only with a desktop equivalent |
| N-10 | offline Whisper fallback | whisper.cpp for Android arm64, Windows x64, Linux x64 via `:platform`; model downloaded on demand (75–190 MB); accuracy = CER vs Gemini on 3 clips |
| N-11 | RNNoise (`arnndn`) | the filter must exist in all three ffmpeg builds; model file as data; judged by the measured noise floor |
| N-12 | highlight / Shorts finder | reuses beat importance |
| N-13 | audiobook / story video | long-form TTS + cover + waveform; reuses the MV storyboard engine |
| N-14 | Manual AI path | copy the prompt → any chatbot → paste JSON → §6.7 validation; extends P10-4; no WebView |
| N-15 | Gemini Live API (fast TTS / transcription) | personal key only |
| N-16 | official publish | YouTube Data API; TikTok Content Posting API (OAuth; public posting needs TikTok's app review) |
| N-17 | from 5C: voice clone (paid tier), vocal separation, smart reframe, auto caption placement, word karaoke | as before (D-48) |
| N-18 | elder voice style (pitch + tempo + EQ) | judged by read-back CER + the bench quality score, not by ear |

**Track S — Stable 1.0** (parallel, small; never blocks Phase 11)
- S-1 = P11-0c.
- S-2: one automated end-to-end test per core flow (Recap, Subtitles, Dubbing, Voice & Audio, Music Video) with fakes + real ffmpeg on Linux and Windows CI, plus Android graph tests.
- S-3: reference renders per flow + an AudioCheck report (no clipping, loudness target, coverage).
- S-4: release notes and a `v1.0.0` tag when S-2 and S-3 are green on one commit — only when the owner says go. Phone results are recorded separately whenever the owner checks (visual rows only).

---

## 11. PR order

1. P11-0 (one docs PR; commits a → b → c)
2. P11-1 `lexicon-match`
3. P11-5a `speech-numbers` converter — pure; read-back (P11-3) and the bench normalise numbers with it
4. P11-10 `ai-validate-repair` — read-back, lint fixes (P11-6b) and later AI jobs use the shared helper
5. P11-2a → P11-2b `audio-check`
6. P11-3 `read-back`
7. P11-4a `voice-bench` → bench run → P11-4b config numbers
8. P11-5b `speech-numbers` integration → the numbers default gate (§7 P11-5)
9. P11-6a → P11-6b `burmese-lint`
10. P11-7 `lexicon-suggest`
11. P11-8a → P11-8b → P11-8c `prompt-v2`
12. P11-9, P11-11, P11-12 (P11-13 optional)
13. Phase 12: P12-0 … P12-6
14. Phase 13: P13-0 … P13-7 (P13-0 may run early)
15. Phase 14 one item at a time; Track S alongside

Size: Phase 11 ≈ 19 PRs (+1 optional) · Phase 12 ≈ 8 · Phase 13 ≈ 9.

---

## 12. PR description template

```text
Card:     P11-x `slug` — spec next-level.md §…
Files:    …
Parity:   Android / Windows / Linux — code path + test for each
Evidence: IMPLEMENTED / AUTOMATION_VERIFIED / PHONE_PENDING (what exactly)
Audio:    if output audio can change — AudioCheck or bench evidence; no "listened" claims
AI cost:  if any — requests + token range; approval card shown
UI:       layout matrix (360 / 412 / 840 / 1024 dp × font 1.0 / 1.3 / 2.0 × EN / MY)
CI:       6/6 green (run link)
```

---

## 13. Defaults the agents may use (PLAN Open Questions Q-55…Q-60; none blocks)

- **Q-55** Numbers as words: off by default (opt-in per project; SAFE only). New projects get it on by default only after the P11-5 gate passes (DECISIONS line); existing projects are never switched on automatically.
- **Q-56** Lexicon: boundary matching for every entry, older ones too; an older entry whose matches change shows "Matches changed" until the user keeps whole words or turns on "Also inside words"; affected takes show stale; nothing is re-voiced automatically.
- **Q-57** Confirm above 300 k tokens per run; no budget cap until the owner sets one.
- **Q-58** Speaker truth for P12-0: subtitles that name speakers, else labels the owner adds by watching.
- **Q-59** Read-back thresholds 10 % / 25 % CER until the bench calibrates them per voice.
- **Q-60** Stable 1.0 tag only when the owner says go.

---

## Appendix A — New UI strings (EN / MY), starter set for `UiStrings.kt`

| Key | EN | MY |
|---|---|---|
| `audio_check` | Audio check | အသံစစ်ချက် |
| `audio_ok` | Audio looks fine | အသံ အဆင်ပြေတယ် |
| `audio_quieter` | Quieter than the other takes | တခြား take တွေထက် တိုးတယ် |
| `audio_louder` | Louder than the other takes | တခြား take တွေထက် ကျယ်တယ် |
| `audio_clip` | Distorted (clipping) | အသံကွဲနေတယ် |
| `audio_pause` | Long pause inside ({s} s) | ကြားမှာ ရပ်တာ ကြာတယ် ({s} စက္ကန့်) |
| `audio_cut` | The end may be cut off | အဆုံးပိုင်း ပြတ်နေနိုင်တယ် |
| `audio_fast` | Very fast ({r} syllables/s) | မြန်လွန်းတယ် (တစ်စက္ကန့် {r} လုံး) |
| `audio_slow` | Very slow | နှေးလွန်းတယ် |
| `audio_nofit` | {s} s longer than its clip | clip ထက် {s} စက္ကန့် ပိုရှည်တယ် |
| `read_back` | ✨ Read back | ✨ ပြန်ဖတ်စစ် |
| `read_back_info` | AI writes down what the voice says and compares it with the text. It is a check, not a guarantee. | အသံက ဘာပြောလဲကို AI က စာပြန်ချပြီး မူရင်းစာနဲ့ တိုက်စစ်တယ်။ အာမခံချက် မဟုတ်ဘဲ စစ်ချက်တစ်ခုပါ။ |
| `read_back_same` | Matches the text | စာနဲ့ ကိုက်တယ် |
| `read_back_diff` | {p} % different | {p} % ကွဲနေတယ် |
| `numbers_words` | Read numbers as words | နံပါတ်တွေကို စကားလုံးနဲ့ ဖတ် |
| `numbers_ask` | Say “{w}”? | “{w}” လို့ ဖတ်မလား။ |
| `lint_latin` | English letters in the spoken text | အသံဖတ်စာထဲ အင်္ဂလိပ်စာလုံး ပါနေတယ် |
| `lint_script` | Letters from another language | အခြားဘာသာ စာလုံး ပါနေတယ် |
| `lint_ending` | Same ending {n} lines in a row | အဆုံးသတ် {n} ကြောင်း ဆက်တိုက် တူနေတယ် |
| `lint_meta` | Talks about the video (“{p}”) | ဗီဒီယိုအကြောင်း ပြောနေတယ် (“{p}”) |
| `lint_long` | Too long for its time | အချိန်နဲ့ မဆံ့ဘူး |
| `lint_only` | Only lines with warnings | သတိပေးချက်ပါတဲ့ စာကြောင်းများသာ |
| `fix_preview` | Preview fix | ပြင်ပုံ ကြည့်မယ် |
| `fix_ai` | ✨ Fix flagged lines | ✨ သတိပေးထားတဲ့ စာကြောင်းတွေ ပြင်မယ် |
| `suggested` | Suggested | အကြံပြုထား |
| `confirmed` | Confirmed | အတည်ပြုပြီး |
| `lex_inside` | Also inside words | စကားလုံးအတွင်းမှာပါ အစားထိုး |
| `lex_changed` | Matches changed | အစားထိုးတဲ့နေရာ ပြောင်းသွားတယ် |
| `lex_keep` | Keep whole words | စကားလုံးအပြည့်ကိုပဲ အစားထိုး |
| `speaker` | Speaker | ပြောသူ |
| `speakers_find` | ✨ Find speakers | ✨ ပြောသူ ခွဲရှာ |
| `watch_mode` | Watch the video (AI sees the picture) | ဗီဒီယိုကို AI ကြည့်ခိုင်းမယ် (ပုံရိပ်ပါ) |
| `upload_note` | A low-quality copy is uploaded to Google and deleted after the run (Google keeps it at most 48 hours). | အရည်အသွေးနိမ့် မိတ္တူကို Google ဆီ တင်ပြီး အလုပ်ပြီးရင် ဖျက်မယ် (Google က အများဆုံး ၄၈ နာရီ ထားတယ်)။ |
| `cost_range` | About {lo}–{hi} tokens · {n} requests | token {lo}–{hi} ခန့် · request {n} ခု |

Counts reuse the existing `စစ်ဆေးရန် {n}`.

---

## Appendix B — Sources

- §4 patterns come from a static review of popular apps (owner's notes, not in the repo).
- CI run of `d052526`: https://github.com/Alalkipgen/Auto-Flow/actions/runs/46330262222
- Gemini video understanding: https://ai.google.dev/gemini-api/docs/generate-content/video-understanding
- Media resolution: https://ai.google.dev/gemini-api/docs/media-resolution
- File input methods: https://ai.google.dev/gemini-api/docs/generate-content/file-input-methods
- Rate limits: https://ai.google.dev/gemini-api/docs/rate-limits
- Google APIs Terms of Service: https://developers.google.com/terms

Related: [phone QA](../PHONE-QA.md), [UI language](../UI-LANGUAGE.md), [live AI workflow](../../.github/workflows/live-ai.yml).
