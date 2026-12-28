# Plan

What is open now: where things stand, the owner's open decisions, the on-device models, what was closed and the risks.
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

## Also in v1.0.2

Owner decision (2026-12-05): v1.0.2 is released once, when the fixes (CHANGELOG, Unreleased) and
everything here are done. Everything planned here is done, the new app icon included (DESIGN.md ›
App icon, `docs/brand/`). **v1.0.2 is released** (2026-12-11) on the owner's go, by
`.github/release-tag.txt` → `v1.0.2` ([RELEASE.md](RELEASE.md)); like v1.0.0 and v1.0.1, the on-device rows
in [V1-QA.md](V1-QA.md) stay open and ship beside the packages. The fixes from the code audit of 2026-12-06 (release safety, busy states that
always end, Android double taps, input guards) go into v1.0.2 too (CHANGELOG).

Caption Fit and Caption Place (GLOSSARY) are in v1.0.2 too: captions in every tool are measured in pixels,
placed as one block inside the frame, and drawn the same in the preview and the export (V1-QA 4.5–4.7).

A movie or video is copied into a project only when the disk there holds it and 0.5 GB more, and a copy
that stops part-way leaves nothing behind (CHANGELOG, Disk check before a movie copy).

## v1.1.0: Download Page, updates and link import

Owner decision (2026-12-13): v1.1.0 carries all of this, released once on the owner's go by
`.github/release-tag.txt`. Every item ends shipped, a choice or deleted (DECISIONS › Ship, choice, or delete).
**v1.1.0 is released** (2026-12-13) by `.github/release-tag.txt` → `v1.1.0` ([RELEASE.md](RELEASE.md)), with
every item below shipped. The Link gate passed 31 of 31 on Linux after one fix round
([perf/link-gate-linux-2026-12-13.md](perf/link-gate-linux-2026-12-13.md)); Facebook has 6 links (the public ones
found signed out), and Windows and Android gate runs are still owed.

- **Download Page** (GLOSSARY): GitHub Pages of this repository, built by the `pages` job after `release`,
  with `latest.json`, checksums, install steps and the desktop source zip on the release.
- **Update notice and One-tap update**: the notice reads `latest.json`; Android downloads, checks and hands
  the APK to the system installer; a computer opens the Download Page.
- **Model mirror**: every `models-1` file also in `Alalkipgen/autoflow-models`, tried with the same SHA-256.
- **Link import** ([specs/link-import.md](specs/link-import.md)): direct video file links, then Facebook,
  TikTok and YouTube through YFT's extractors, and Android's share sheet for links. Each site ships where it
  passes the Link gate.
- **Link gate**: `tools/link-gate/links.txt` (NASA public domain and Creative Commons links), fixed before
  the first run; 9 of 10 per site, 5 of 5 direct.

## v1.2.0: learned from a reference recap app

Owner decision (2026-12-13): six items from checking a reference recap app against Auto Flow, one PR
each, each shipped or deleted (DECISIONS › Ship, choice, or delete), released once on the owner's go.
**v1.2.0 is released** (2026-12-13) by `.github/release-tag.txt` → `v1.2.0` ([RELEASE.md](RELEASE.md)), with
all six items shipped; Voice pace was merged on the owner's decision after its fix round.

- **Clip matcher from the block's own take**: done. A block with a current take gets the clip that take
  needs; the pace counts current takes only, without their lead.
- **Saved Gemini marks**: done. Daily limit, no free quota, refused key and spent marks are kept across
  restarts by a print of the key, never the key; a key cooling after a per-minute 429 is passed over
  for the session.
- **✨ Shorten for Recap**: done. Smart Fit's last step, sized from the measured take, with its own prompt
  and approval; the Dub shorten prompt is versioned word for word beside it. Gate passed 9/10, Written register
  kept 3/3 ([perf/recap-shorten.md](perf/recap-shorten.md)).
- **Voice pace**: done. Each voice's measured syllables per second sets the script's syllable budgets, the fit
  chip and lint's Too long for Recap. Gate: run 1 failed on Kore (2 lines); the fix round passed 2/2 measured voices
  (Thiha 1113 → 271 ms, Nilar 518 → 223 ms) with the Gemini voices not measured, Gemini's daily TTS limit
  ([perf/voice-pace.md](perf/voice-pace.md)). Merged on the owner's decision (2026-12-13).
- **Plot from Wikipedia**: done. Find plot under the Story summary takes a film's plot from English Wikipedia,
  searched and picked by the owner, with the source line. Gate passed on its first run: 20/20 right article in
  the top 5, 20/20 plots of 500 characters or more, on Linux ([perf/wiki-gate-linux-2026-12-13.md](perf/wiki-gate-linux-2026-12-13.md)).
- **Film moments**: done. A block the owner marks (🎬 Film moment on its Script card) plays the film's own
  sound with no narration or caption in the render, with 150 ms fades and the music ducked; the live preview
  marks it. Gate passed on its first run: the film's sound −0.01 dB from the source with the voices kept and
  removed, the music −9.1 dB over it, the first and last 20 ms at 8 % of the level, narrated clips unchanged
  (`FilmMomentFfmpegTest`).

## Since v1.2.0

On `main`, not yet released (CHANGELOG, Unreleased).

- **Paused jobs** can be cancelled or removed from Jobs, so a paused run no longer keeps the Needs-you
  badge lit (DESIGN.md › Screens, Jobs).
- **Drag caption on preview** works on Recap Style, between captions too, and the big Play, layer picking
  and Dubbing's hide boxes give way to its handle (specs/movie-recap.md, Captions; specs/dubbing.md).
- **Gemini only**: the second cloud AI service is gone; saved choices move to Gemini and its saved key
  is deleted. Manual AI is unchanged (ARCHITECTURE.md › AI).
- **Link import quality**: chips pick any offered height up to 1080p; the default stays selected, and an
  expired link never turns into another quality (specs/link-import.md, Flow).
- **Link import from Instagram**: Link gate on Linux (data-centre address) Instagram 10/10; VK 8/10, then
  7/10 after one fix round; Vimeo 0/10; X 0/10. Only Instagram has code (specs/link-import.md, Gate).
- **Android picker cache**: fonts and model configs added in Settings are copied into app storage, and
  old picker copies are deleted at app start (ARCHITECTURE.md › Storage, sync and security).
- **Zawgyi to Unicode**: the Zawgyi warning on an imported subtitle converts it in one tap
  (specs/subtitles.md, Source).

## Timing work

Owner decisions (2026-12-10), all taken as recommended. Timeline zero is the source's first video frame,
clips sit on whole output frames, the preview is the export, and old projects open and render the same.
The timing work is merged (#615–#626).

- **Frame-exact cuts:** every clip covers whole output frames; 60 cuts drift by at most one frame.
- **Sync check past its tolerance:** warn and record in `result.json`; the export is never blocked.
- **Sync check tolerance:** ±2 frames (≈83 ms at 24 fps).
- **Audio that starts before the video:** trimmed to the first video frame; the picture never moves.
- **Next range (Smart Fit):** removed from the Fit card; a saved value loads as Extend.
- **Movie sound during Freeze:** an 80 ms fade, then silence.
- **Recommended fit:** the default for new projects; old projects get a Recommended chip and Apply
  recommended, and never change by themselves.
- **Voice speed limits:** per voice from the Voice Bench: Kore, Puck and Thiha 1.05×, Nilar 1.15×,
  Charon and unmeasured voices 1.00×.
- **Speed method for Edge voices:** `atempo` stays; SSML rate is measured in the Voice Bench.
- **Dub timing edits and approval:** approval covers the line id and spoken text; a timing change only
  re-runs the fit check.
- **Voice offset:** −1000…+2000 ms, clamped to the previous line's voice end + the minimum gap.
- **Recap block lead:** 0–1000 ms per block, default 200 ms.
- **Onset of old Recap takes:** measured in memory when the project is shown, so the preview matches the export;
  written with the next save or the first render (opening never writes); no re-speak.
- **Word karaoke style:** `\k` step highlight per syllable, not a sweep.
- **Word karaoke scope:** off by default (a project switch); Recap, Dubbing, Music Video lyrics and
  same-language Subtitles; hidden for translations.
- **MPEG-TS/PS sources** (also when named `.mp4`): rewrapped as MKV on import with the streams
  copied, the sound as FLAC when it cannot be copied; refused only when neither works (#629).
- **`.ts`, `.m2ts` and `.mts` in the picker:** not offered for now; revisited after one release of
  the rewrap with no failures and a real-sample run (AVCHD `.mts`, OBS `.ts`, an HLS capture, a
  Blu-ray `.m2ts`).

## AI and API work

The AI and API audit of 2026-12-10 is merged in its planned order (DECISIONS.md › AI services):

- **Keys go only to their service** (#632): `models.json`, `upload.json` and redirects can no longer
  send a key to another host.
- **Movie Recap Edge voices at their own pace** (#633): Speak all with an Edge lock at 20 a minute.
- **Run budget on every paid run** (#634, #640): every paid card at Start and every long job before
  each part; a part that paused counts what it used.
- **Busy Gemini keys hand work on sooner** (#636): at most a minute on one key, a long wait goes to a
  free key, a Watch job switches off a refused or not-allowed key, the key test ends at a rate limit.
- **Token counts and Gemini voice prices** (#637): every token of Transcribe and Gemini voices is
  counted, a request that never left is not, and the dub card prices Gemini voices at their own rate.
  Transcribe keeps its default thinking (the A/B bench, `docs/perf/transcribe-thinking.md`).
- **AI polish** (#638): the saved keys read once a request, Watch uploads stop resending a refused
  chunk, Edge voices ask once more after a blip, a subtitle sheet waits 90 s, the diagnostic report
  masks old keys in headers.

Where the work differs from the audit's plan, by decision: text keeps its 180 s timeout (a Write
script part may take 150 s); a Watch 400 at another offset goes on from the File API's count; Edge
retries a lost connection as well as a timeout or 5xx; Watch keeps its `files.get` before each window
as the check that the video is still there; the dub card's Gemini voice rate is the published price,
not measured again live (the cost bench's dub used the free Edge voices).

## Config only VM work

Heavy stages on a Linux VM from Config only packages ([specs/vm-work.md](specs/vm-work.md)). In order:

1. Phone baseline check (the owner's phone, no code): open.
2. Open package over project: done. Packages record `packedFrom`; a listed project asks Replace or Open
   as copy (copy is the main button when it changed since); Replace keeps `project.json.bak`, the video
   and artifacts; a project saved after packing renders its own doc.
3. Package from any step: done. Package for VM in the Dubbing step bar on every step names where the VM
   starts (`run` in `render.json`: `TRANSCRIBE`, `SPEAK` or `RENDER`). A rewrapped `.ts` keeps its
   original size, so Open package also accepts the owner's `.ts` and rewraps it on the way in (Subtitles
   and Dubbing; Movie Recap keeps its copy's size only).
4. Sound in package: in progress. Done: `PauseFinder` reads with the video's lead, and
   `SourceSound.packageArgs` writes the 16 kHz mono FLAC (same click and pauses as the video, tested on
   late and early sound). Package for VM carries it as `sound.flac` (`sound` in
   `render.json`: file, `videoKey`, length); opening a package and return packages leave it out. TS and
   VFR fixtures: speech starts within 1 ms and pauses within one frame of the video's (an MPEG-TS with
   late sound rewrapped as the app does first). Open: the size for the owner's 10-min clip.
5. VM run: in progress. Done: `AutoFlow --run` transcribes on device from the package's sound and
   writes `<name>-back.zip`, `<name>.srt` and `run.log`; it speaks with Edge or on-device voices (a
   Gemini voice stops at a gate); `AutoFlow --fetch-models transcribe|speak` fetches the models into
   the home; the package dialog gives the VM only voices it runs; the phone says when another version
   made a return and refuses a newer project format; it renders (VM render).
6. VM render: in progress. Done: Link import keeps the link in the project (`SourceVideo.link`);
   the package dialog says where the VM gets the video (or takes a pasted link); `--run` renders
   after speak or as the stage with the video from `--source` or fetched by its link (kept in
   `--home`); another copy passes the copy check (picture size, length, sound within one frame);
   Remove the original voices runs voice removal on the VM (`--fetch-models remove`) or stops; a
   take too long for its line stops before render. Open: the owner's checks (a YouTube copy, a
   shifted copy, a phone render to compare).
7. Translate with a chat app: in progress. Done: `ChatTranslate` exports Translate's lines as
   `.srt`, reads a chat app's answer, refuses a changed file with the cue named and checks each line;
   the Translate step's "Chat app (.srt)" way (also without a text service) shares the file, keeps
   the export in project state (`subtitles.chat`), imports a file or a paste and fills the good lines
   after a confirm; Copy instructions (with or without the lines), Export the lines left, long films
   in parts of 100 lines. Open: the owner's clip in the Gemini, ChatGPT and Claude apps.

Decided later: On-device translate gate, then One-trip dub.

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
- **Background image with no picture.** Open the picture picker on the first tap instead? Default:
  no; the preview shows black bars.
- **Expedited AI jobs on Android.** Ask Android to start AI jobs as expedited work, which allows more
  background starts within a quota? Default: no; a refused job pauses with Resume.
- **Closing during a render.** Ask "Stop the render and close?" first? Default: no; closing stops it.
- **Late suggested lyric times.** Clamp a suggested lyric start to the song's length? It changes saved
  timings. Default: no; only the storyboard split guards against it.
- **Windows signing.** Unsigned for v1.0.0; a free open-source certificate (SignPath Foundation, one
  manual approval per release) after it.

## On-device models after v1.0.2

Every on-device model below ran its gate; the verdicts are in `config/models.json` and each card's Detail sheet
(On-device choices, Platform split by memory).

- **Speech for English, Japanese and Korean.** Choices after Gemini; no default of 500 MB or less passed
  ([perf/on-device-asr-candidates.md](perf/on-device-asr-candidates.md)). SenseVoice reads Japanese and Korean
  below the bar (CER 8.8 / 9.2 % against 6.2 / 5.9 %), a labeled choice. English passes with Parakeet TDT 0.6B v2
  (4.7 % WER, timing 24 / 25, no text on silence or music, 60 min without a crash), a choice as its download is
  661 MB; Japanese's candidate downloads 656 MB, and Korean's (Zipformer, 76 MB) read 12.4 % CER against the bar
  5.9 %. Qwen3-ASR 0.6B (987 MB) is a choice for Chinese (7.2 % CER, Gemini 7.9 %) and a "Less accurate" one for
  Korean (5.9 % against 5.8 %); for English and Japanese a smaller model reads better. Qwen3-ASR 1.7B (our int8
  export, 2.35 GB) passed for Chinese, Japanese and Korean (6.9 / 5.8 / 5.1 % CER) and is a labeled choice for English
  (3.2 % WER, timing 20 / 25); its 4.75 GB peak makes it Desktop only
  ([perf/on-device-asr-qwen3.md](perf/on-device-asr-qwen3.md)).
- **OCR for English.** Failed on recall after its fix round (73 of 76 lines, 96.1 % against 97.0 %; precision rose
  to 97.3 %), so a labeled choice ([perf/ocr-on-device.md](perf/ocr-on-device.md)).
- **Burmese speech (Nara SAR).** Runs on the pinned sherpa-onnx 2.0.1 with no new code, 1.26 % CER
  on 60 FLEURS dev clips, real-time factor 0.14 ([perf/on-device-asr-burmese.md](perf/on-device-asr-burmese.md)).
  Its gate passed (6.9 % syllable error, Gemini 14.6 %), so it is the Burmese default. It also times Burmese
  takes without Edge's words (30 / 36 ms against the pauses' 67 / 90 ms) and reads back takes without a number
  on the device, free (0 of 48 good takes flagged, Gemini 4).
- **Burmese voices (Nara Mini).** Four voices passed their gate ([perf/nara-mini.md](perf/nara-mini.md)):
  Shoon is the default free offline Burmese voice, Thazin, Ko Banyar and Htet Myat are choices (the last two at 0.85× /
  0.95× after one fix round). The Kotlin frontend matches the Python reference on every parity line and the Kotlin
  synthesis matches its sound (same length, r ≈ 0.999); one voice (190 MB) is downloaded at a time from the voice
  picker and removed in Settings (runner: real-time factor 0.1–0.3, peak 628 MB).
- **Voice clone (VoxCPM2).** Its gate reached the floor ([perf/voice-clone.md](perf/voice-clone.md)): it sounds like
  the reference voice and passes AudioCheck once levelled, but one reference voice read back at 5.7 % against the bar
  4.6 %. It is **My voice**, a ⚠ choice after the other Burmese voices, with the user's consent and their clip kept on
  the device; Desktop only (peak 4.3–5.2 GB).
- **Left:** phone speed and memory of the on-device steps (QA rows 3.3–3.8; a Detail sheet shows a phone line once
  measured, and it never blocks), and a Windows take with My voice's packed program (QA row 3.9).

## Closed

The former backlog: each item ended shipped, a choice or deleted (DECISIONS › Ship, choice, or delete).

- **On-device speech for English, Japanese and Korean; on-device OCR for English.** Labeled choices (above).
- **Speaker gender.** Deleted: Find speakers' gender scored 65 % against the gate's 90 %; the user sets it.
- **A smaller Read back all.** Deleted: the pick of takes worth a request caught 53 % of bad takes against 95 %.
- **R8 shrinking.** Dropped: the app was never tested shrunk, and Koin, JNA and sherpa-onnx find classes by name,
  so keep rules would need upkeep the owner has no time for.
- **Quick runs as one background job.** Shipped (DECISIONS › Quick runs as one background job).
- **Phone figures.** Folded into the Detail sheet's phone line, shown when measured (above).

## Risks

- **Edge voices are unofficial.** Microsoft may slow or refuse the free read-aloud service; the job
  says so and a Gemini voice still works.
- **Model names change.** Gemini retires models; the app reads the repository's
  `config/models.json` once a day and moves a retired model last, so a fix is a config change.
- **Free-tier limits.** Gemini's free quota can run out mid-run; jobs pause and resume, and Manual AI
  needs no quota.
- **The `.deb` menu folder.** On a system without a desktop menu the install stops with "No writable
  system menu directory found"; `sudo mkdir -p /usr/share/desktop-directories` and install again.
- **Clean up sound under a non-English Windows folder.** Not tested: voice removal with its models
  under a user folder with Burmese letters may fail to open them. If it does, copy the models to an
  ASCII-only app folder first.
