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

## Also in v1.0.2

Owner decision (2026-12-05): v1.0.2 is released once, when the fixes above and everything here are
done. Start here after the fixes. One PR each, in this order; a new feature gets its GLOSSARY name
first.

- **Recap caption fit.** Movie Recap gets the Lines (1 / 2) and Length (Short / Long) chips that
  Subtitles, Dubbing and Music Video use (`BurnFitChips`, glass). Default: 2 lines and Long, which is
  today's line length, so existing projects render the same; Short is shorter by Subtitles' ratio
  (30 / 42). Saved per project beside the caption style, not in it, as Music Video keeps
  `lyricLines` and `lyricLength`, so choosing a look preset (`matchingCaptionPreset`) keeps them
  (`@EncodeDefault(NEVER)`). Preview, burn and `.srt` use the same fit (`RecapRender` and
  `RecapPictureControls` read it). Changing the lines drops dragged chunk times back to the
  caption's window. Update the Movie Recap spec ("at most two lines").
- **Render package: Config only.** A package without the big videos: project, render plan, used
  artifacts and font.
  - Movie Recap, Subtitles and Dubbing leave out the source video.
  - Music Video leaves out the shots' videos; a project without any (song, lyrics and storyboard
    only) is packed as it is.
  - Open package asks for the missing videos, checks each by size and length and copies them into
    the project as an import does; a different file says which size and length it expected.
    `AutoFlow --render` takes them with `--source <file>` (Music Video: `--source <folder>`) and
    stops with the same message.
  - The card says a Config only package is not a backup.
- **What Chatbox AI does not cover.** Settings → AI & keys: Chatbox AI answers text and Transcribe
  only; burned-in subtitles read by AI, Watch and Gemini voices always use the Gemini key (Edge
  voices and on-device engines need no key). Behind the section's ⓘ; a one-line warning only when
  Chatbox AI is chosen and no Gemini key is saved. The Chatbox Transcribe note moves behind ⓘ too.
  No routing change.
- **Quick tool tiles.** Quick Subtitles and Quick Dub use the Subtitles (blue) and Dubbing (amber)
  tiles with one shared Lightning badge in the corner. No new artwork. Check with DESIGN.md that the
  badge does not read as Music Video's Draft (Fast).
- **Text clean-up of the newest screens.** Source card, voice cards, Shorts, Watch and the on-device
  cards. First a list per screen of what goes or moves behind ⓘ, for the owner to confirm; then one
  PR per screen group. Keep empty and error states, cost confirms and warnings that change a
  decision. Layout tests in English and Burmese.
- **Cost before every AI run.** Most is built: ≈ tokens and requests on the source cards, Watch,
  Find speakers, Read back and Lint fixes, and today's requests per model in Settings. Find the AI
  confirm cards without an estimate (Write script, Translate, Speak all with Gemini voices,
  Storyboard …) and add one from `CostEstimate` and `config/models.json`; no bench numbers in code.
  Dollars only as "on the paid tier". No live quota: the API sends no rate-limit headers.
- **Background render check.** Renders already run as Android foreground work (`RenderWorker`) and
  AI jobs in `AiWorker`. Check that they keep going on a phone (Android 12 or later, and one Samsung)
  and on the computer; fix what fails, with a test where one is possible:
  - app in the background and the screen off through a long render: progress, Cancel, the file;
  - notifications turned off (Android 13+): the render still runs;
  - Android 15 allows dataSync and mediaProcessing work 6 hours in 24 in the background: when it
    runs out, the job stops with that reason. Today `RenderWorker` rethrows the stop, so WorkManager
    runs the render again; read the stop reason instead;
  - the foreground check (`getRunningServices` 1.5 s after the start) on the Samsung: if it misses a
    running service, check again a few times; keep the check;
  - Quick Subtitles and Quick Dub: Android 12+ refuses to start their next step while the app is in
    the background, so a run stops between steps (an AI step pauses with the reason, a render step
    fails). Both pause the same way, with a notification naming the next step; tapping it opens the
    project, where Continue goes on. A step that has started keeps running;
  - the app swiped away or killed mid-render: no second run, no left-over part file, the job says
    it stopped;
  - battery saver and the phone maker's app sleep;
  - computer: minimised, screen locked, sleep and wake.
  No resume after the app is killed (it needs pipeline checkpoints; a later decision).
- **Multiple Gemini keys.** Settings holds up to 5 Gemini keys, used in order, each in secure
  storage and never logged. Keys may come from different Google accounts (DECISIONS.md). Each key
  stays inside its own limits:
  - per-minute or daily comes from the quota the 429 answer names (`QuotaFailure`, its `quotaId`
    with PerMinute or PerDay); `GeminiWire.classify` reads only `limit: 0` and the retry delay today.
    A 429 that names no quota is per-minute;
  - a per-minute limit waits on the same key (the retry delay; `RpmPacers` per key, today per job
    kind); a daily limit, or the same key answering 429 again after a full minute's wait, moves to
    the next key;
  - a job stays on one key until that key reaches its daily limit;
  - Watch's uploaded video stays with its key: `upload.json` keeps the key's slot, never the key;
    another key uploads the video again, with the cost shown (today `FileUploader.ensure` returns
    the other key's 403);
  - every key tries the first model before any key falls back to the next one; a missing model
    (404) moves to the next model at once, and `limit: 0` skips that model on that key;
  - requests are counted per key and model; Settings shows each key's count today;
  - a key that fails authentication is marked bad in Settings and skipped;
  - every key at its daily limit: the job pauses with "All keys at their daily limit", the reset
    time (midnight Pacific) and Resume;
  - the section's ⓘ: use accounts kept for this, not your main one; keys from one Google project
    share its limits.
  Nothing hides which app or account sends a request.

- **New app icon.** The owner's logo (2026-12-05): three see-through rounded play shapes, violet,
  cyan and pink, overlapping, with a white play in the middle, on dark navy. It replaces today's
  placeholder (a violet triangle and a cyan bar in `ic_launcher_foreground.xml`) wherever the app
  shows its own icon. Use the owner's files as they are; do not redraw or recolour the mark.
  - Source: `AutoFlow-Logo.zip` from the owner (`AutoFlow-Logo.svg` with the background,
    `AutoFlow-Mark.svg` transparent, PNG 16 to 1024 px, `AutoFlow.ico`, `SHA256SUMS.txt`). Check the
    zip's SHA-256 against the one the owner gives, then `sha256sum -c SHA256SUMS.txt`; stop on a
    mismatch. Commit the two SVGs and `SHA256SUMS.txt` to `docs/brand/` as the master copy.
  - Android: adaptive icon. Background: the logo's navy (`#0B1020` or its radial gradient).
    Foreground: the mark, all of it inside the 66 dp safe circle of 108 dp. Monochrome (themed
    icons, Android 13+): a one-colour mark (the three shapes as one with the play cut out), not the
    colour foreground as today. VectorDrawable has no gradient transform, so the SVG's elliptical
    gradients need PNG foregrounds (mipmap-mdpi to -xxxhdpi, 108 to 432 px) or a vector checked
    against the SVG render.
  - Windows: `nativeDistributions.windows.iconFile` is `AutoFlow.ico` (EXE, installer, Start menu,
    desktop shortcut).
  - Linux: `linux.iconFile` is the 512 px PNG (the .deb's menu entry).
  - Window: `Window(icon = …)` in `Main.kt`, so the title bar and taskbar show it.
  - Check: 16, 32 and 48 px still read as a play button; the Android launcher with circle, squircle
    and rounded-square masks and as a themed icon; `windows-installer` and `linux-deb` still pass.
    DESIGN.md gets a short App icon note pointing to `docs/brand/`.
  Nothing else in the app changes: the logo layer and Brand Kit hold the user's own logos.
  Independent of the items above, so it can go at any time.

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
- **Quick runs as one background job.** Quick Subtitles and Quick Dub start a job per step, so on
  Android 12+ a run in the background stops between steps; one job for the whole run would go on.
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
