# Plan

What is open now: where things stand, the owner's open decisions, the backlog and the risks.
Decisions already made are in [DECISIONS.md](DECISIONS.md). Tests and runbooks are in
[TESTING.md](TESTING.md); release steps in [RELEASE.md](RELEASE.md). Feature names follow
[GLOSSARY.md](GLOSSARY.md).

## Where things stand

- **v1.0.0 was released** (2026-12-04): the Android APK (release build, stable key), the unsigned
  Windows EXE and the Linux `.deb`, from `main`. Every built tool is in its step with no feature
  flags; what did not pass its gate was removed.
- The five tools — Movie Recap, Music Video, Subtitles, Voice & Audio and Dubbing — plus Quick Recap,
  Quick Subtitles and Quick Dub run on Android, Windows and Linux.
- The phone + PC session in [V1-QA.md](V1-QA.md) was not a condition of the release; its rows are
  open and ship beside every package.
- **v1.0.1 is released** (2026-12-04), from `main` like v1.0.0: the computer's Home no longer
  crashes once a project has a picture (the card art answered an intrinsic size by asking for an
  infinite height); an error nothing caught on the computer now leaves a crash log; the Fake AI
  switch is gone, so a fresh install asks for a Gemini key instead of answering with samples (the
  fakes are test-only).
- The repository was cleaned after the release: old plans, handoff notes, spikes and screenshots
  removed, docs rewritten per topic, work labels in comments replaced by feature names.

## Fixes for the next release

Bugs found in a code review after v1.0.0 and checked against the code. One PR each, in this order;
a fix's line goes when its PR merges. Each needs a test.

- **Smart Fit numbers on any system language** (all): a speed-up or slow motion render fails on a
  system set to Burmese or a language that writes `1,5`; ffmpeg must always get `1.5`.
- **Background image with no picture** (all): tapping Background image before a picture is picked
  crashes the preview; show black bars, as the render does.
- **Crash screen before the app's wiring** (Android): when start-up wiring fails, the app crashes
  again before the crash screen can show the report.
- **Picked files copied off the main thread** (Android): picking a large movie freezes the app.
- **AI jobs refused in the background** (Android 12+): when the system refuses to run the next AI
  job in the background, it fails silently and stays Queued; pause it with the reason and Resume.
- **No delete while a render runs** (computer): a project can be deleted while it renders; Android
  already blocks this.
- **Closing the app stops its renders** (computer): ffmpeg and AI jobs keep running after the window
  closes. Do this after the delete guard; both change `InProcessRenderQueue`.
- **Android preview copies only new frames** (Android): the preview copies a picture 25 times a
  second, even while paused.
- **Narrow controls** (all): segmented buttons and the subtitle cue strip crash at a tiny width.
- **Synced lyrics past the song's end** (all): a lyric line that starts after the song ends crashes
  the storyboard split.
- **Voice recordings that were not saved** (computer): a recording that could not be written still
  reports OK.
- **Tool pipes and long timeouts** (all): a tool's pipes are not closed when it ends, and a very long
  timeout ends a run at once.
- **Cancel during measuring** (all): a cancel during the loudness measurement or the Edge voice decode
  is read as a failure.
- **Model download after a refused resume** (all): when the server refuses to resume a download, the
  left-over part file makes every retry fail; start again from zero.

The crash screen and background AI job fixes also need a check on a phone.

## Open owner decisions

Each has a default in force until the owner decides.

- **Shot shortcuts.** Copy prompt (`Ctrl+C`) and approve (`A`) on a selected Music Video shot were
  designed but never built. Build them, and with which selection and approval rules? Default: no.
- **Watch at 0.5 fps.** Three rules still assume 1 fps: the 1 s shortest beat, the bench counting a
  cue as covered within ±1 s of a beat, and the 50 % overlap for duplicate beats. Default: unchanged.
- **Dubbing voice speed.** Stays 1.0 (no speed-up), as measured by the Voice Bench.
- **Read-back thresholds.** 10 % / 25 % CER until the bench calibrates them per voice.
- **Numbers as words for new projects.** Off until the numbers gate passes.
- **mp3 export.** No; it needs an ffmpeg build with libmp3lame, a licence text and the owner's yes.
- **Zawgyi `.srt`.** Detected and warned about; converting needs a conversion table and the owner's
  yes.
- **Background image with no picture.** Open the picture picker on the first tap instead? Default:
  no; the preview shows black bars.
- **Expedited AI jobs on Android.** Ask Android to start AI jobs as expedited work, which allows more
  background starts within a quota? Default: no; a refused job pauses with Resume.
- **Closing during a render.** Ask "Stop the render and close?" first? Default: no; closing stops it.
- **Picker copies on Android.** Delete the picker's copies in the cache after 24 hours? Only once
  every caller is known to copy the file into its project. Default: kept.
- **Late suggested lyric times.** Clamp a suggested lyric start to the song's length? It changes saved
  timings. Default: no; only the storyboard split guards against it.
- **Windows signing.** Unsigned for v1.0.0; a free open-source certificate (SignPath Foundation, one
  manual approval per release) after it.

## Backlog

Not planned for a release yet. Each would need its gate run again.

- **On-device speech for English, Japanese and Korean.** They failed accuracy by about 6 points; a
  stronger model per language on the same engine is the next try.
- **On-device OCR for English.** Failed on precision after its fix round.
- **Dubbing longer than 10 minutes.** Needs Dubbing at ≤ 30 % of the measured tokens; only turning
  Read back all off by default reaches it.
- **Speaker gender.** Find speakers' gender scored 65 % (gate 90 %); today the user sets it.
- **A smaller Read back all.** The pick of takes worth a request caught 53 % of bad takes (gate
  95 %) and was deleted.
- **Text clean-up of the newest screens.** Show state, not rules, on the screens added for v1.0.0
  (Source card, voice cards, Shorts, Watch and the on-device cards).
- **R8 shrinking.** The app was never tested shrunk (Koin, JNA and sherpa-onnx find classes by
  name).
- **Phone figures.** Speed and memory of the on-device steps on a phone (QA rows 3.3–3.5).

## Risks

- **Edge voices are unofficial.** Microsoft may slow or refuse the free read-aloud service; the job
  says so and a Gemini voice still works.
- **Model names change.** Gemini and Chatbox AI retire models; the app reads the repository's
  `config/models.json` once a day and moves a retired model last, so a fix is a config change.
- **Free-tier limits.** Gemini's free quota can run out mid-run; jobs pause and resume, and Manual AI
  needs no quota.
- **The `.deb` menu folder.** On a system without a desktop menu the install stops with "No writable
  system menu directory found"; `sudo mkdir -p /usr/share/desktop-directories` and install again.
- **Clean up sound under a non-English Windows folder.** Not tested: voice removal with its models
  under a user folder with Burmese letters may fail to open them. If it does, copy the models to an
  ASCII-only app folder first.
