# Testing

Everything in CI runs with fake AI providers and no keys. Real AI runs only in the opt-in live
workflow. Phone checks are a manual list ([V1-QA.md](V1-QA.md)).

## Local commands

```sh
export JAVA_HOME=<JDK 21 or newer>          # CI uses Temurin 21
./gradlew check                             # every module, fakes only
AUTOFLOW_EXPECT_FFMPEG=1 xvfb-run -a ./gradlew check -x :app-android:lint -x :app-android:test \
  --rerun-tasks --no-build-cache --continue --profile --max-workers=4 -PuiTestForks=3   # what CI runs
./gradlew :core:desktopTest --tests '*WorkflowRulesTest*'                          # one test class
UPDATE_GOLDEN=1 ./gradlew :core:desktopTest                                        # rewrite prompt goldens, then review the diff
python3 tools/check-labels.py                                                      # no work labels in comments and docs
python3 tools/check-comment-only.py <base>                                         # a "comments only" commit changes only comments
```

- Compose UI tests need `libGL` and a display: run them under `xvfb-run -a` on Linux.
- Render tests use a real ffmpeg when one is on `PATH` (or `AUTOFLOW_FFMPEG`); with
  `AUTOFLOW_EXPECT_FFMPEG=1` a missing ffmpeg fails instead of skipping. Real VLC tests need
  `AUTOFLOW_EXPECT_VLC=1` and VLC 3.0.x.
- On-device engine tests use the real models from `AUTOFLOW_ON_DEVICE_MODELS`
  (`tools/ci-on-device-models.sh <dir>` fetches them with pinned SHA-256).
- Screenshots: `AUTOFLOW_SCREENSHOTS_DIR=<dir>` writes the UI screenshot grid.
- Screenshot suites (`*ShotsTest`, with the text-fit check) and `SubExportBytesTest` run only when their folder is
  set (`AUTOFLOW_GLASS_SHOTS_DIR`, `AUTOFLOW_PR_SHOTS_DIR`, `AUTOFLOW_DIALOG_SHOTS_DIR`, `AUTOFLOW_README_SHOTS_DIR`,
  `AUTOFLOW_SUB_BYTES_DIR`); otherwise they show as skipped. The Screenshots workflow
  (`.github/workflows/shots.yml`) runs them every night and from the Actions tab; run it by hand before merging a
  change to UI words.
- Dubbing export bytes: `DubExportBytesTest` runs by hand with `AUTOFLOW_DUB_BYTES_DIR=<dir>` (else it shows as
  skipped) and writes `<case>.sha256` for every file it made; with `AUTOFLOW_DUB_BYTES_BASELINE=<an earlier run's
  folder>` it fails when any file differs from that run's.
- "Before" pictures: with `AUTOFLOW_SHOTS_BEFORE` set, the subtitle and voice screenshot suites only print their
  text-fit problems (`TEXT_FIT_BEFORE (not checked)`) instead of failing, so a screen can be pictured as it was.
- The models `uiModule` makes get their coroutine scopes from `UiScopes`, which the app graph closes: a test that
  starts the graph with `startKoin` ends every model's coroutines with `stopKoin()`, before `Dispatchers.resetMain()`.
  Models a test makes itself take their scopes from `TestScopes` (close it before `resetMain()`).
- Each test task runs in its module folder and keeps its temp folders in `<module>/build/test-tmp/<task>`, emptied
  at the start of every run; tests never leave folders in the system temp directory.
- README pictures (`docs/readme/`): `xvfb-run -a bash tools/readme-shots.sh` remakes them from
  `ReadmeShotsTest` (Burmese UI, fixture data only). Each is a WebP inside an SVG, so the files are plain
  text; the script needs ImageMagick 7 with WebP. Remake them only when a shown screen visibly changes.
- A skipped prerequisite is never a pass: `tools/ci-test-summary.py` prints executed, failed and
  skipped counts for every job.

## What is tested where

| Layer | How |
|---|---|
| `:core` rules | pure unit tests: gates, stale, fit, story, subtitles, lint, numbers, migration, jobs |
| Prompts | golden tests: the compiler (`core/src/commonTest/resources/golden/`) and the app's prompt files (`docs/prompts/*.md`, the first `text` block of each file is what the app sends) |
| `:ai` | contract tests against fakes and recorded answers (`ai/src/desktopTest/resources/gemini/`) |
| `:media` | ffmpeg argument goldens; real-ffmpeg renders where timing, pixels or loudness is the claim |
| `:ui` | Compose tests with fakes: flows, layout at 360 / 412 / 840 / 1440 dp × font 1.0 / 1.3 / 2.0 × English / Burmese, the no-clipping check ([DESIGN.md](DESIGN.md#checks-for-every-ui-change)) |
| End to end | one automated run per tool (Movie Recap, Subtitles, Dubbing, Voice & Audio, Music Video) with fakes and a real ffmpeg on Linux and Windows |
| `:app-android` | unit tests for the render queue and worker; lint; a restore instrumentation build |

**Preview–export parity.** The live preview and the export place layers and captions with the same
functions; tests compare a preview frame with the exported frame at every ratio: geometry within
±2 % and RGB mean absolute error ≤ 0.08.

**Reference renders.** CI renders one reference video per tool with its AudioCheck report (no
clipping, loudness target, coverage) as the artifact `reference-renders-linux`; see
[perf/reference-renders.md](perf/reference-renders.md).

## CI (`.github/workflows/ci.yml`)

| Job | What it proves |
|---|---|
| `labels` | no work labels in code comments or docs; every push |
| `preflight` | whether the push changes more than docs (`tools/ci-docs-only.py`; on a branch, all it adds to main); docs only skips every job below |
| `check` | `./gradlew check` on Linux with a real ffmpeg, Xvfb and a Myanmar system font (Android lint and unit tests: `android`); UI v3 contact sheets; reference renders; the slowest Gradle tasks |
| `on-device` | speech, OCR, separation and voice removal with the real on-device models |
| `desktop-smoke` | the packaged desktop app starts headless; the command-line render's exit codes; the Linux app download |
| `windows` | `:platform`, `:media` and `:ui` tests on Windows (Myanmar font fallback, screenshots) |
| `windows-installer` | the EXE installs, launches and uninstalls; SHA-256 and manifest; matching sources |
| `linux-deb` | the `.deb` installs, launches and is removed |
| `android` | unit tests; ffmpeg for Android (cached or built from pinned sources); the release APK — not debuggable, its version, the stable key, one ONNX Runtime; lint; the restore build |
| `android-emulator` | an API 31 emulator: a Quick run's five jobs in a row with the app in the background and the screen off, then the control: without the foreground job the next job waits for the app (tried once more a minute later when Android lets the first start through) |
| `desktop-playback` | real libVLC decoder frames, pause, seek, resume and disposal |
| `release` | publishes the APK, EXE and `.deb` — only on the owner's go ([RELEASE.md](RELEASE.md)) |

A push of docs only runs `labels` and `preflight` and nothing else: `README.md`, `CHANGELOG.md`, `AGENTS.md`,
Markdown directly in `docs/` but for `THIRD-PARTY.md` and `V1-QA.md` (both go into the packages), and
`docs/mockups/`. Prompts and bench files under `docs/` are read by tests, so they run the whole CI, as do
a tag, a force push and a new branch with no common commit with main. Commits that change only code
comments may carry `[skip ci]`; the last commit of a PR runs the full CI.

Tests in CI always run: `check` uses `--rerun-tasks --no-build-cache`, and the `windows` tests and the Android
unit tests use `--rerun`, so no test result or screenshot comes from the Gradle cache. A newer push to a branch
cancels that branch's older run; runs on main and on tags always finish.

CI runs the `:ui` test classes in several JVMs at once: three in `check` (`-PuiTestForks=3`, with
`--max-workers=4`) and two on Windows (`-PuiTestForks=2`). A local run keeps one unless you pass the property.
Set it back to 1 to rule out a clash between parallel tests.

## Live AI runs

`.github/workflows/live-ai.yml`. Opt-in, never part of normal CI. Needs the secret `GEMINI_API_KEY` (optional `GEMINI_API_KEY_2` and
`CHATBOX_API_KEY`). Start it from the Actions tab (pick a suite and a key), or push a change to
`.github/live-ai-run.txt` with lines `suite = <name>`, `key = primary | second` (and for the voice bench
`part = all | voices | numbers`). Locally: `./gradlew :ai:desktopTest -PliveAi=true --tests
'*<Name>LiveTest*'`. Each bench stays under 250,000 tokens (`AUTOFLOW_BENCH_MAX_TOKENS`) and uploads
its report as an artifact.

| Suite | Measures | Report |
|---|---|---|
| `gemini` | one real request per service | [perf/gemini-live-2026-11-19.md](perf/gemini-live-2026-11-19.md) |
| `voice-bench` | voices × speeds: AudioCheck and read back; the numbers check | [perf/voice-bench.md](perf/voice-bench.md) |
| `lyric-timing` | suggested lyric times against a synced song | — |
| `prompt-eval` | models and prompt versions on a fixed set | [perf/model-prompt-eval.md](perf/model-prompt-eval.md), [perf/prompt-v2-eval.md](perf/prompt-v2-eval.md) |
| `speaker-bench` | who speaks each line, and gender | [perf/speaker-bench.md](perf/speaker-bench.md) |
| `watch-bench` | Watch the video: tokens, beat coverage | [perf/watch-bench.md](perf/watch-bench.md) |
| `elder-voice` | the elder voice chain | [perf/elder-voice.md](perf/elder-voice.md) |
| `ocr-subtitles` | Read burned-in subtitles with Gemini | [perf/ocr-subtitles.md](perf/ocr-subtitles.md) |
| `cost-bench` | tokens per 10-minute source for every tool | [perf/cost-bench.md](perf/cost-bench.md) |
| `asr-bench` | on-device speech to text against Gemini | [perf/on-device-asr.md](perf/on-device-asr.md) |
| `ocr-bench`, `ocr-fix` | on-device subtitle reading | [perf/ocr-on-device.md](perf/ocr-on-device.md) |
| `sep-bench` | on-device voice separation | [perf/separation.md](perf/separation.md) |
| `tts-my` | on-device Burmese voices (Nara Mini) against Edge | [perf/nara-mini.md](perf/nara-mini.md) |

The voice clone gate has its own workflow, `voice-clone.yml` (a change to `.github/voice-clone-run.txt`): the model
files, takes in two reference voices, 10 minutes on each CPU build (x64, arm64 with and without dot-product), then the
read back ([perf/voice-clone.md](perf/voice-clone.md)).

Other measured reports: [read back](perf/read-back.md), [burned-in subtitle dedupe](perf/ocr-dedupe.md),
[speech denoise](perf/denoise.md), [Shorts finder](perf/highlights.md), [Manual AI](perf/manual-ai.md),
[Dubbing limits](perf/dubbing-d0.md), [the blind prompt reading](perf/prompt-v2-reading.md).

## Phone checks

[V1-QA.md](V1-QA.md) is the release checklist for the owner's phone and PC; it ships beside every
package. Automation is not phone proof: Android process death, real notifications and the owner's
device are checked by hand. `tools/selftest-fixtures.sh` makes the media for Settings → Self-test.
Its **My voice: 10 minutes** button is the phone run behind the clone model's `phone` figures
([voice-clone.md](perf/voice-clone.md), "In the app").

## Early spike results

Measured before the features were built; the code follows them.

- **Gemini on the free tier:** `gemini-3.5-flash` answers structured JSON on a free key; it can return
  503 when busy, and the API sends no rate-limit headers, so the app paces requests itself and retries
  with backoff. Image generation is a manual path.
- **Desktop playback (VLCJ):** `CallbackVideoSurface` passed 7/7 checks on Linux and Windows; first
  frame in ~400–800 ms; RV32 buffers need row padding; a paused player redisplays its frame;
  `timeChanged` does not fire on a paused seek (the app asks for the frame itself). A trimmed VLC is
  about 95 MB.
- **Burmese captions:** libass is the main path, a Skia PNG overlay the fallback; ffmpeg `drawtext`
  breaks Burmese stacking (it shapes as Latin). Font size calibration: Noto Sans Myanmar × 2.184,
  Pyidaungsu × 1.724.
- **Phone render (Redmi Note 13 Pro, Android 16):** ffmpeg 9.0.2 — concat 2.4 s, ASS captions 2.4 s,
  a 1080p mix 14.3 s with an 810 MB peak; preview 6.7× and export 1.1× real time.
