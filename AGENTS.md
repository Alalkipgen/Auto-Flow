# AGENTS.md — rules for anyone changing Auto Flow

Auto Flow is a free, open-source app for Android, Windows and Linux, maintained by the repository
owner and shared publicly from its Download Page. Optimise for correctness, small diffs, tests without
API keys, and never losing user data.

## Read first

1. this file
2. [docs/PLAN.md](docs/PLAN.md) — where things stand and what is open
3. [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)
4. [docs/DESIGN.md](docs/DESIGN.md) for any UI work
5. the spec in [docs/specs/](docs/specs/) for the tool you touch
6. [docs/DECISIONS.md](docs/DECISIONS.md) — do not re-open settled decisions
7. [docs/GLOSSARY.md](docs/GLOSSARY.md) — the names to use

## Hard rules

- **Never delete or change an artifact file** under `artifacts/`. Artifacts are immutable and named by
  content hash; only `project.json` pointers change. The one exception is the user's own guarded
  whole-project **Delete permanently**; never run it on real user data while developing or testing.
- **Never automate Google Flow** — no browser automation, cookie reuse or private endpoints. Flow is a
  manual handoff ([specs/music-video.md](docs/specs/music-video.md#references-and-flow-handoff)).
- **Never hardcode** model names, quotas, credit costs or prices in logic; they live in
  `config/models.json` and change.
- **API keys** live only in platform secure storage (Windows DPAPI through `:platform`, Android
  Keystore) — never in code, logs, test fixtures or `project.json`.
- **All AI calls go through `:ai` interfaces.** Tests of UI and `:core` run with `Fake*Provider`s;
  CI uses fakes only. The app itself has no offline AI mode: only tests wire the fakes.
- **Human-facing vs model-facing text:** human text is in `…My` fields (Burmese by default, or the
  language the user works in; lyrics stay exactly as written). Text sent to image or video models is
  in `…En` fields, always English. Never mix them, never translate silently.
- **Approval gates live in `:core` (`WorkflowRules`)**, not in the UI; the UI only shows state.
- Writes to `project.json` are atomic (temp file → fsync → rename).
- No new third-party dependency without a line in DECISIONS.md saying why.
- A built feature ships with no flag; an unfinished one is not merged.

## Names, comments and docs

- **No work labels.** Comments, docs, commit messages and PR titles name the feature ("Smart Fit",
  "Read back", "Watch the video") — never a phase, task, decision or question number. A comment says
  what the code does and why, in plain English.
- **A new feature gets its name first.** Add it to the Feature names table in GLOSSARY.md, then use
  that name in UI text, code comments and docs.
- Docs are in English and short. Burmese appears only as data (UI strings, prompts, test inputs,
  sample output) and in the README's short Burmese welcome.
- `python3 tools/check-labels.py` must pass.

## Workflow

- Branch per task: `work/<slug>`. Never commit to `main` directly.
- One task = one PR; keep PRs under ~400 changed lines where possible.
- Before coding: restate the task, list the files and spec sections. If the spec is unclear, write the
  question under "Open owner decisions" in PLAN.md instead of guessing.
- After coding: update PLAN.md and the spec, add or adjust tests, run `./gradlew check`.
- Commit messages are one plain sentence about the change, e.g. `Keep caption chunk edits when a
  block is trimmed`. A push of docs only (`tools/ci-docs-only.py` names them) runs only the label
  check, with no `[skip ci]`; a file a build or test reads is never on that list. Commits that change only
  code comments may end in `[skip ci]` (`tools/check-comment-only.py` proves a commit is comments only).

## Code conventions

- Kotlin Multiplatform. Shared code in `commonMain`; platform code through `expect` / `actual` only in
  `:media` and `:platform`.
- Compose Multiplatform for all UI, one composable tree for every width; no Android-only UI
  libraries in shared modules. Screens use only `ui/theme` tokens and `ui/components`.
- kotlinx.serialization; every persisted model has `@SerialName` and a `schemaVersion`. New optional
  fields use `@EncodeDefault(NEVER)` so older files stay byte-identical.
- Errors: sealed result types at module boundaries; no exceptions across modules.
- Coroutines and Flow; no RxJava. DI with Koin.
- Every UI string is a `UiText` entry with English and Burmese text and the same placeholders.
- Tests in `commonTest` / `desktopTest` with kotlin-test; prompt goldens in
  `core/src/commonTest/resources/golden/`.

## Definition of done

- [ ] The spec section the change relies on is named in the PR description
- [ ] Unit tests for `:core` / `:ai` logic; UI has at least a test with fakes
- [ ] `./gradlew check` passes; the CI `android` job builds the APK
- [ ] PLAN.md and the spec are updated
- [ ] `python3 tools/check-labels.py` passes
- [ ] No TODO without an issue link

## When unsure

Prefer the simpler design and the one that keeps user data recoverable. Write the question down. Do
not invent features that PLAN.md does not list.

## Code map

- **Shell and navigation:** `ui/shell/AppShell.kt` (routes) and `ui/shell/StudioV2Nav.kt`
  (`StudioV2Dest`: Home, Projects, Library, Jobs; bottom nav, rail, sidebar).
- **AI jobs:** `AiJob`, `AiJobKind`, `AiJobState`, `AiJobExecutor` in `:core`; `AiJobStore` saves to
  the app's `ai-jobs/`; `RpmPacer` paces requests; desktop runs jobs in-process, Android in one
  WorkManager chain.
- **Library:** `Library`, `BrandKit`, `SavedVoice`, `MusicItem`, `FontItem`, `Preset` in `:core`
  `library/`; `LibraryStore` keeps `library/library.json`; `LibraryModel` applies items to the open
  project (a copy, never a link).
- **Smart Fit:** `FitChoice` and the `smartFit` limits of `config/tools.json` in `:core`
  `recap/SmartFit.kt`; `RecapFitCard` shows the choices.
- **Quick Recap:** `QuickRecap` in `:core` `recap/`; `recap.quick` keeps the wizard's stage;
  Quick Subtitles and Quick Dub use `QuickRun`.

## Environment

- JDK 21 or newer (CI: Temurin 21). In the agent sandbox:
  `export JAVA_HOME=/usr/lib/jvm/java-25-amazon-corretto.x86_64`.
- Compose UI tests need `libGL` and a display on Linux: `xvfb-run -a ./gradlew check`. Render tests
  need ffmpeg on `PATH`. See [docs/TESTING.md](docs/TESTING.md).
