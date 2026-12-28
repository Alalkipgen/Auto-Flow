# Decisions

Decisions in force, by topic: what, why and when. They are the owner's unless they say otherwise.
Older and replaced decisions stay in git history. Feature names follow [GLOSSARY.md](GLOSSARY.md).
A change to a decision is a new line here, in the same pull request as the code.

## Product rules

- **Free public app, no backend.** Anyone may download, use, change and share it: the source is MIT
  (`LICENSE`), the desktop packages GPL-3.0 because of VLCJ, with their source on every release. Still no
  backend, accounts, billing, telemetry, cloud render or custom sync; a project is a folder and Syncthing or a
  folder copy is the sync. Why: the owner shares it publicly and still runs nothing. (2026-11-10, public
  2026-12-13)
- **Burmese for people, English for models.** Human-facing text lives in `…My` fields, in the
  language the user works in; text for image and video models lives in `…En` fields, always English.
  The app never translates between them silently. (2026-11-10, Music Video lyrics 2026-11-30)
- **Own or licensed footage.** Movie Recap and Dubbing are for videos the user owns or may use: a
  rights tick on a new Recap and the notice repeated on export. (2026-11-12) The rights tick is also asked on
  every link import. (2026-12-13)
- **No automation of Google Flow or signed-in pages.** Videos are made by hand in Google Flow; the app
  prepares, tracks and takes the result back. No browser automation, cookie reuse or private endpoints for
  Flow or any signed-in account. Why: account risk and breakage. (2026-11-10) Link import reads public video
  pages signed out (Link import rules) and never signs in. (2026-12-13)
- **Link import rules.** A pasted or shared link to a public YouTube, Facebook, TikTok or Instagram video, or to a
  video file, is looked up signed out and downloaded into the project like a picked file. Never: sign-in,
  the user's cookies or browser, download services of others, private, paid, age-checked or DRM videos,
  playlists or channels. Cookies a site sets during one lookup stay in memory, go back only to that site's
  hosts and end with the lookup. The extractors come from YFT. Why: users bring their videos from where they
  keep them, and YFT is the owner's maintained code. (2026-12-13) Instagram
  was added after passing the Link gate; VK, Vimeo and X did not pass and have no code. Stream lists (HLS or DASH)
  are never downloaded. (2026-12-28)
- **Ship, choice, or delete.** A built feature ships in its step with no flag; one that fails its gate gets
  one fix round, then its code is removed, and a partial pass ships only the part that passed.
  Settings keeps keys, defaults and storage only. Why: the owner cannot maintain the app often, so
  v1.0.0 had to be complete and small. (2026-12-02) Amended: after the fix round, an on-device model that meets
  its floor is kept as a labeled choice, as it is, with no more work (On-device choices); below the floor its code
  is removed. Every item ends shipped, a choice, or deleted. (2026-12-11) `linkSites` in `config/models.json` is
  a remote stop for a broken site, not a feature flag: a stopped site says so and offers file import.
  (2026-12-13)
- **Updates.** The app reads the Download Page's `latest.json` at most once a day; a newer version shows on
  Home. Android downloads it, checks its SHA-256 and the stable signing certificate and hands the APK to the
  system installer; a computer opens the Download Page. No setting; nothing is sent but the request.
  (2026-12-13)
- **Free first among defaults.** Every source card lists the free ways first (the video's own subtitle tracks, an
  `.srt`, on-device engines), then each AI way with its ≈ token range. (2026-12-02) Amended: on-device choices
  come after Gemini and are never defaults; only an on-device default goes first. (2026-12-11)
- **Never pay twice.** Results are kept by their inputs (text hash per block, take key per line,
  read-back and audio-check caches), and the same job is never queued twice. Paid again only when the
  user asks (Transcribe again, Watch again, Speak again). (2026-12-02)
- **Audio is checked without listening.** No task, test or QA step needs a person to listen. Audio is
  accepted on AudioCheck, read back and the measured pitch and length. (2026-11-30)
- **Phone checks never block.** The owner tests on the phone when he wants; work never waits for a
  phone test. The QA list ships beside every package. (2026-11-20)
- **Prompts in our own words.** Every prompt is written for Auto Flow, versioned in `docs/prompts/`
  and checked word for word by a test. (2026-11-30)

## Platforms and toolchain

- **Kotlin Multiplatform and Compose Multiplatform.** One shared UI and core for Android, Windows and
  Linux. Why: the owner's Kotlin experience and code shared with the YFT app. (2026-11-10)
- **Android is a first-class target.** The phone does everything — AI, Flow in the browser, import,
  render, export — because the owner has no PC at hand. Desktop layouts adapt the same composables.
  (2026-11-11, 2026-11-21)
- **Toolchain.** Kotlin, Compose Multiplatform, AGP, Gradle, kotlinx.serialization, coroutines, Ktor
  and Koin are pinned as one set in `gradle/libs.versions.toml`. Koin for DI (no Hilt), test-only
  `kotlinx-coroutines-test` and `ktor-client-mock`, `kotlinx-coroutines-swing` on desktop for the
  Main dispatcher. A new dependency needs a line here first. (2026-11-10, 2026-11-15)
- **YFT libraries.** `core-model`, `extractor-api`, `extractor-sites` and `youtube-solver` come as jars
  from YFT's `lib-N` releases through an exclusive Ivy repository, pinned by SHA-256 in
  `gradle/verification-metadata.xml` like sherpa-onnx; their sources go into the desktop source bundle.
  Why: link import uses the owner's maintained extractors, not copied code, JitPack or a submodule.
  (2026-12-13)
- **quickjs-ng `qjs` for YouTube's player script.** quickjs-ng 0.18.0 (MIT) runs the yt-dlp ejs solver
  scripts on every platform: static builds for Windows x64, Linux x64, and Android arm64 and x86_64 as
  `libqjs.so`, mirrored on `models-1` and pinned by SHA-256. No WebView engine and no PoToken. Why: one engine
  that the same offline vectors test everywhere, about 2 MB per package. (2026-12-13)
- **Link import placement.** Link rules and states in `:core`; extractors, HTTP, downloads and the solver
  in `:platform`; the merge in `:media`. No new module. (2026-12-13)
- **Android ffmpeg render.** Android runs a bundled GPL ffmpeg 9.0.2 (arm64, libx264, libass) built
  from pinned sources in `tools/ffmpeg-android/`, driven by the same render compiler as desktop.
  Media3 Transformer only when that ffmpeg cannot run. Why: the Self-test passed all renders on the
  owner's phone. (2026-11-11)
- **Desktop playback.** Windows and Linux play video through VLCJ 4.8.3 and a separately installed
  64-bit VLC 3.0.x; VLC is not bundled. Without VLC, still frames and Exact Frame still work. A paused
  seek is confirmed before its picture is shown. (2026-11-10, 2026-11-16, 2026-11-30)
- **Android platform choices.** Media3 ExoPlayer for playback; Android Keystore AES-256-GCM for the
  key file; WorkManager for renders and AI jobs as foreground work. (2026-11-11)
- **API key storage.** Windows DPAPI through JNA (current user), Android Keystore; the key is never
  in code, logs, fixtures or `project.json`. (2026-11-10)

## Projects and data

- **A project is a folder.** `project.json` plus immutable, content-hash named artifacts with a
  `.meta.json` sidecar. The project index `~/.autoflow/projects.json` is a rebuildable list, not a
  database; losing it loses nothing. (2026-11-10)
- **Stale is computed.** Every generated artifact records what it was made from; stale = a recorded
  input no longer matches. Stale never blocks viewing or export, only later generation. A shot whose
  spec changes loses only its storyboard approval. (2026-11-10, 2026-11-12)
- **Atomic, locked saves.** `project.json` is written to a temp file, synced and renamed, with the
  previous copy kept; a save based on an older revision is refused, not merged. (2026-11-15)
- **Migration keeps work.** Old projects open in the current format or are recovered from their v1
  backup; a valid current project is never replaced by its backup. (2026-11-15, 2026-11-16)
- **Forward-compatible data.** New optional fields are not written while unset, so older projects
  keep their bytes, and data a newer app wrote is kept by an older one. (2026-11-20)
- **Removed projects.** Remove → Removed projects → Restore or Delete permanently. Delete permanently
  is the only time artifacts are deleted, after an explicit confirmation. (2026-11-20)
- **Project storage and backup.** Android keeps projects in the app's external files folder, with
  Backup and Restore as a zip in `Download/AutoFlow/`. (2026-11-11)
- **Picked files that settings point to are kept.** A font or model config picked on Android is copied into
  app storage before its path is saved, and the picker's cache copies older than 24 hours are deleted at app
  start, except any an older install's settings still use. Why: the cache grew without limit. (2026-12-28)
- **Thumbnails are cache.** Taken with ffmpeg, kept in the app cache outside every project, never an
  artifact. (2026-11-21)
- **Render package.** One project with only what its render needs, as a zip that another phone, PC or
  a Linux server (`AutoFlow --render`) renders. Why: render on a stronger machine. (2026-11-21)

## AI services

- **Gemini free tier with the user's key.** Text, transcription, voices and watching use Gemini's API
  with the user's own AI Studio key. A Google AI Pro subscription is not an API key. (2026-11-10)
- **Model config is data.** Model names, candidates, limits and costs live in `config/models.json`,
  never in code. The app reads the repository's copy once a day when it passes its checks. (2026-11-10,
  2026-12-02)
- **Model fallback.** Each task tries its candidates in order with backoff on 500 / 503 and on 429 with
  a short retry delay; a model that answers "not available" goes last for the session. A Gemini 400
  that says the model does not take a setting sent to it (thinking, media resolution) counts as "not
  available" (it is refused before the model runs, so nothing is billed); any other 400 stops the job.
  Voices never change silently. A timeout (180 s; 90 s for a subtitle sheet and the key test, whose
  answers are small) or a lost connection pauses the job instead: the
  request may already be billed, so no other model is paid to do the same work; only a request that
  never left the device is asked again by itself. Write script asks a part that timed out again only
  when the user goes on, in halves. Text keeps 180 s because a Write script part may take 150 s.
  With Gemini keys, a per-minute 429 leaves that model cooling on that key for its retry delay, this
  session only: the next call asks another key first, and waits for the first key free (within the
  minute) only when every key that may ask the model is cooling. The day's daily limit, no free quota
  and spent marks and refused keys are saved (Saved Gemini marks, `gemini-marks.json` in the app files)
  by the first 16 hex characters of each key's SHA-256, never the key; daily and no free quota end at
  midnight Pacific, a new key in a slot starts clean, and saving or testing a key forgets its slot.
  Why: a restart or the next call should not pay a request to learn again what Gemini already said.
  (2026-11-10, 2026-12-02, 2026-12-07, 2026-12-10, 2026-12-13)
- **Capability router.** One place picks who answers each kind of AI work (Gemini, Edge,
  Manual), read from Settings on every call. (2026-12-02, 2026-12-04)
- **No offline AI mode.** The Fake AI switch is gone: the app always uses the real services, and a
  fresh install asks for a Gemini key on Home. Manual AI and Edge voices still work without a key. The
  fakes stay in `:ai` for tests only, and a test checks that no app code uses them; an old settings
  file with the switch still loads. Why: an offline mode on by default made new users think AI worked
  when it only returned samples. (2026-12-04)
- **One cloud AI service.** Gemini is the only cloud AI for text and transcription; Manual AI stays
  for text, voices stay Gemini or Edge. A second paid service is gone; an install that used it moves to
  Gemini and its saved key is deleted. Why: one key and one set of models to keep working.
  (2026-12-28)
- **Manual AI.** Any text step can run without an API call: copy the request into any chatbot, paste
  the JSON answer. It is on every AI confirm card. (2026-12-01, 2026-12-02)
- **One prompt set.** The v2 prompts for Recap script, Dubbing and Subtitles translation; the v1 set
  is deleted. Why: lint score 54.7 → 91.9 with no regressions on the fixed eval set. (2026-12-02)
- **Flash for every text task.** `gemini-3.5-flash` stays first for every text task, with thinking set
  per task (`text.thinking`). Why: Flash-Lite scored far lower. (2026-12-02)
- **Transcribe thinking.** Transcribe sends no thinking setting, so the model thinks as it does by
  default. Why: in the A/B bench (`docs/perf/transcribe-thinking.md`, run 48671648546) `minimal` and `low`
  saved about 10 % of the tokens but lost line timing (Japanese and Korean starts, English error +1.7 and
  +9.9 points). Run the bench again before changing it, for example with a new Transcribe model. (2026-12-10)
- **Cache order.** The requests of one run start with the same text so Gemini's implicit cache bills
  that part lower; every run logs the cached tokens. (2026-12-02)
- **ID-locked answers.** Every answer keyed by IDs is checked (each ID once, nothing unknown) and
  repaired once; a part that still fails fails alone. (2026-11-30)
- **Run budget.** A confirm card shows requests and tokens before any paid run; above 300 000 tokens
  it asks again, and a run stops before the request that would pass its budget. Every paid run keeps
  the cap: its card at Start, and a long job before each part, counting what each part used (also one
  that paused); Resume after a budget stop goes on past it. (2026-11-30, 2026-12-01, 2026-12-10)
- **No retry that cannot help.** A Watch upload chunk refused for its key ends the upload at once, and
  a 400 at the offset the File API already has ends it without the wait. An Edge voice line that timed
  out, lost its connection or met a 5xx is asked once more on a new connection; a socket is never kept for
  the next line, as Edge's own client does, since the service is unofficial. (2026-12-10)
- **Reference images by hand.** Copy the image prompt, make the picture in AI Studio or Flow, import
  it. (2026-11-10)
- **Gemini keys from several accounts.** Up to five Gemini keys, which may come from different
  Google accounts. The owner accepts the risk: Gemini limits count per project, and Google's API
  Terms forbid getting around documented limits, so Google may treat this as that and suspend those
  projects or accounts. The app keeps each key inside its own limits and never hides who sends a
  request. (2026-12-05)

## Movie Recap

- **Story blocks.** The recap script is a story of blocks; each block has its text, speech text, take
  and source scenes. (2026-11-13)
- **Source.** The movie's text subtitle tracks are extracted offline; with no subtitles, Scene
  transcription sends only the audio of the picked scenes. (2026-11-13)
- **Write script in parts.** Long recaps are written in parts matched by scene number, sized from the
  measured pace, and resume after a failure. Custom length has no practical limit. (2026-11-30)
- **Script presets.** Optional prompt modules (content, tone, hook) saved per recap; with none picked
  the prompt is the plain one. (2026-11-30)
- **Story memory.** Optional cast facts on the project's characters: confirmed facts are locked,
  suggested ones are hints. (2026-11-30)
- **Layers and Looks.** Blur boxes, logo, watermark, title text, border and background are layers in
  0–1 of the frame; blur boxes over the movie's own subtitles sit in 0–1 of the movie picture.
  (2026-11-13, 2026-11-14)
- **Live preview.** The steps play the picture with layers, captions, voice and music before any
  render, placed by the export's own functions within ±2 %. (2026-11-13, 2026-11-21)
- **Film moments.** The owner marks a block as a film moment (never the model): no narration or caption, the
  film's own sound at gain 1.0 with 150 ms fades at its clip edges, the music at the duck level over it. The
  film's sound is in the render only; the live preview shows a marker instead (playing movie sound live on
  VLCJ and ExoPlayer was rejected: it would reverse Live preview for a preview-only gain). Checked without
  listening by `FilmMomentFfmpegTest`. (2026-12-13)
- **Smart Fit.** A take longer than its block offers, in order: cut long pauses, speed the voice,
  slow the picture, shorten the text (✨ Shorten, with approval). Limits from the Voice Bench: no voice
  speed-up, picture down to 0.8×. ✨ Shorten aims below the longest take a fit can still hold, from the
  measured take, and changes nothing until the owner applies a block. Dubbing voices stay at 1.0 too.
  (2026-11-13, 2026-11-30, 2026-12-13, 2026-12-28)
- **Plot from Wikipedia.** The Story summary can take a film's plot from English Wikipedia, searched and picked
  by the owner (never automatic), as editable text with "Source: Wikipedia (CC BY-SA 4.0)" and the link; two
  signed-out API GETs with the app's User-Agent, no other site. The gate passed 20/20 and 20/20 on its first run
  ([perf/wiki-gate-linux-2026-12-13.md](perf/wiki-gate-linux-2026-12-13.md)). (2026-12-13)
- **Voice pace.** Recap's syllable budgets use each voice's measured syllables per second, learned after
  Speak all and after a render from the project's current takes, instead of a fixed 4. A sample needs 30 s
  of speech and 60 syllables at 2–8 a second; the first is kept, later ones move the pace by speech ÷ 10 min
  (0.2–0.5). Budgets round it to 0.1 within 3–5 and keep it for the whole run, so the system prompt and a
  run's shared prefix never change (*Cache order*); the story keeps the rate it was written at, so lint
  checks old stories as before. No setting; the cost estimate, the Watch outline and Dubbing keep their
  rates. Why: Thiha speaks about 5.5 syllables a second and Nilar 4.5, so a fixed 4 left their recaps
  short of the film. (2026-12-13)
- **Quick Recap.** A Home wizard over the same data and rules — movie → length → style — that stops at
  Story for approval. (2026-11-13)
- **Watch the video.** Opt-in, off by default, with its cost card first. A small proxy (≤ 360p, mono)
  is uploaded once to the Gemini File API in resumable chunks and watched in 55 s windows at 0.5 fps by
  default (1 fps the other choice). Why: 0.5 fps kept the story at about half the tokens. The 1 s shortest
  beat, the ±1 s cue cover and the 50 % duplicate overlap stay as for 1 fps. (2026-12-01, 2026-12-02,
  2026-12-28)
- **Beat ledger.** The beats are an artifact behind an approval gate; every edit is a new ledger that
  needs approval again. The script is one outline request over the approved beats, then Write
  script's parts. (2026-12-01)
- **Clip matcher.** Code, not the model, picks one film range per block for its speech, snapped to
  cuts, never using film twice unless it is a repeat. (2026-12-01) A block with a current take gets
  the clip that take needs (lead, voice, pause), never shorter; the others are estimated from the pace
  of the current takes only. (2026-12-13)
- **Shorts ideas and Save clip.** Shorts ideas come from beat times and importance with no request;
  Save clip copies the stretch as it is on the media task queue. (2026-12-01)
- **Remove the movie's voices.** Off by default; on, the sound under the narration keeps only the
  film's music and effects. (2026-12-03)

## Music Video

- **Original lyrics are the source of truth.** Lyrics stay exactly as written in any language; the
  scene language is Burmese, English or Both. (2026-11-30)
- **Write it myself.** A storyboard with no AI: shots from the song and clip length, lyrics attached
  exactly or marked estimated. (2026-11-30)
- **Lyric timing.** Line times are tapped or come from Gemini; when they match the current lyrics,
  shots are cut on the synced lines, otherwise the timing is labelled estimated. (2026-11-12,
  2026-11-30)
- **Snap cuts to beat.** Cuts move to the nearest detected beat (±250 ms, shots ≥ 2 s), from our own
  beat tracker. (2026-11-12)
- **Lyrics changed.** A banner with three choices when the lyrics change after the storyboard; new
  versions carry the unchanged shot specs. (2026-11-30)
- **Story outline and Similar shot hint.** The analysis also returns one outline line per section;
  "Similar to #07" is found by word overlap with no AI. (2026-11-30)
- **Style & Preview.** Lyric style, place and safe area, Brand Kit, watermark, song fades and
  dissolve, caption languages, title / end card and karaoke; the preview is the export. A lyric
  translation is sent only after a confirm card. (2026-11-30)
- **Prompt staleness.** A compiled prompt records its spec, global style and characters. (2026-11-12)

## Subtitles

- **Tool projects.** Subtitles, Voice & Audio and Dubbing are ordinary project folders with their own
  mode, shown in Projects with a mode chip. (2026-11-20)
- **Subtitle document.** One immutable `st` document per version, with stable cue IDs, original and
  Burmese text. (2026-11-20)
- **Transcription.** Whole-video transcription sends audio only, in parts of at most 10 minutes cut at
  silence, as a resumable job. (2026-11-20)
- **Translation.** Translating to Burmese is an explicit action with a confirm card, line-aligned, in
  everyday spoken Burmese by default (Formal offered); hand-edited lines are kept. (2026-11-20)
- **Read burned-in subtitles.** ffmpeg samples the bottom strip at 2 fps; a scan with no request keeps
  only the strips where the text changes, then Gemini reads them in sheets. (2026-12-01, 2026-12-02)
- **On-device for Chinese.** Transcribe and Read burned-in subtitles run on the device for Chinese only;
  other languages use Gemini. Why: only Chinese passed the accuracy gates. (2026-12-03) Amended: Chinese
  stays the default; English, Japanese and Korean speech and English burned-in subtitles are labeled
  choices (2026-12-11).
- **On-device choices.** Each on-device model's `gate` in `config/models.json` gives a verdict per
  language: `default`, `pass` or `below`; no verdict, not shown. Only a passed gate with a download of at
  most 500 MB is the default. A choice comes after Gemini, a `below` one labeled less accurate, and is
  never picked by itself (Quick runs included). A choice needs error within twice the allowed error,
  timing at least 75 %, no crash, a clean licence and a bench run; its score (`bench` in
  `models.json`) is shown beside the label, and a test holds every pinned score to its verdict. At most three on-device options per
  use and language (My voice, a voice cloned from the user's clip, is a use of its own). Why: the owner wants every useful model reachable without lowering the default.
  (2026-12-11) Amended (owner, 2026-12-12): the floor depends on the use. Speech to subtitles, a draft the user
  reads and fixes, may be a choice up to `max(2 × bar, 15 %)` with no upper cap; OCR (a missed line is invisible)
  and voices keep twice the bar; anything used by itself (defaults, Quick runs, word timing, offline Read back)
  needs the bar. Two guards are never relaxed: at least 95 % of a speech model's letters in the language's own
  script, and 10 min of sound in at most 10 min on the runner. An error within 1.5 points of its bar or floor is
  judged on 50 clips, not 25. Why: a cap or a flat 15 % would be stricter than today's floor on the hardest
  languages (Burmese: 2 × bar = 35.2 %); the guards stop garbage, not a cap. No current verdict changes.
- **Burned subtitles fit the frame.** One or two lines and short or long lines, by default from the
  frame. (2026-11-21)
- **Export.** Burmese text by default, Original offered. A Zawgyi `.srt` is detected and warned about,
  not converted on import. (2026-11-20)
- **Zawgyi converted only on request.** The warning's **Convert to Unicode** runs the Rabbit converter's
  rules (WTFPL) into a new version; the Zawgyi version stays. Why: the file must not change silently, and
  importing it again should not be needed. (2026-12-28)

## Voice & Audio and voices

- **Voice sources.** Recorded, a voice service, or an imported file. (2026-11-12)
- **Voice lock.** The exact model, voice and language of a take; changing it asks before re-speaking.
  (2026-11-13)
- **Edge voices.** Microsoft Edge's free read-aloud voices (Thiha, Nilar) with no key, beside Gemini,
  at their own pace (20 requests a minute). Unofficial: if it refuses, the job says so. Why: the owner
  has no Azure key. (2026-11-20, 2026-11-21)
- **Audio formats.** Exports are m4a and wav; an `.m4a` is always a sound file. No mp3 without an
  ffmpeg build change; mp3 export is not planned (libmp3lame, its licence and a new build).
  (2026-11-20, 2026-11-30, 2026-12-28)
- **Speech (RNNoise).** Clean up sound's speech noise reduction is ffmpeg's `arnndn` with RNNoise's
  original model, shown only where it can run. (2026-12-01, 2026-12-03)
- **Elder voice.** An ffmpeg chain on an Edge take (pitch, tempo, warmth, limiter), judged by read
  back, AudioCheck and pitch. (2026-12-01)
- **Voice removal.** On-device separation (two models, min-spec, 3 dB lower music under speech) is a
  render-queue task with its models downloaded on request after memory and storage checks. Why: it
  passed its gate after one fix round. (2026-12-03)
- **On-device Burmese voices.** Nara Mini v1's four voices (Apache-2.0) speak Burmese on the device: one voice
  (190 MB) downloaded at a time from the voice picker, removed in Settings; Shoon is the default free offline Burmese
  voice, Thazin, Ko Banyar and Htet Myat are choices. Latin words go through Pronunciation entries, then misaki's US
  lexicon (Apache-2.0; its symbols are already in the model's phoneme set, where CMUdict's ARPAbet would need a
  mapping), then letter spelling — never eSpeak (GPL-3.0). The host caps the encoder's lead silence at 8 frames and
  applies each voice's pace from `config/models.json` (Ko Banyar 0.85, Htet Myat 0.95) through the running total of
  the durations. Why: Gemini TTS doubles in price on 2027-01-01 and Edge voices need a network; all four passed their
  gate, two after one fix round (docs/perf/nara-mini.md). (2026-12-11)
- **Hear a voice before its download.** A picked Nara Mini voice that is not downloaded shows "Hear {name} before
  you download: a short sample" with Play: Voice Bench lines 1 and 5 from that voice's last gate takes, 0.4 s apart
  (≈ 8 s, ≈ 400 KB WAV, `tools/voice-sample.py`), mirrored on `models-1` and pinned by size and SHA-256 in the voice's
  `sample`. The first tap fetches it into `<models>/samples/` (kept; a voice's Remove keeps it), then it plays —
  ExoPlayer on Android, Java Sound on a computer. Why: 190 MB is a lot to download to learn whether a voice suits a
  video, and the gate's own takes are what the voice really sounds like. (2026-12-12)
- **Voice cards.** A Library card keeps a character's voice, tone and speed for the next project.
  (2026-12-03)

## Dubbing

- **Picture fixed.** Dubbing never changes the picture; only the voice side fits (cut pauses, use the
  pause, then "too long"). Voice speed limit 1.0. (2026-11-20, 2026-11-30)
- **Custom length, no ceiling.** A dub past 10 minutes needs the owner's consent per video, given on a
  card with the whole-dub estimate (tokens, USD, time per voice provider, disk, budget, Android's
  background limit). Why: the owner chose it over the failed token-cost gate; safety comes from the
  windowed, resumable stages and the disk checks, not from a length. (2026-12-09)
- **Data.** A Dubbing project keeps its video and lines in `project.subtitles`; the mixer mixes in
  stems of 50 cues to stay under Windows' command-line limit. The voice track is made in windows of
  about 10 minutes cut where no line sounds and read by the export through the concat demuxer: disk
  grows linearly, there is no 4 GiB WAV limit, and an edit makes one window again.
- **Six steps.** Video → Translate → Dub script → Voice → Style → Export. Style holds caption style,
  hide boxes, watermark, sound and Brand Kit, shared with Movie Recap. Export offers Original, 1080p
  or 720p, never enlarging. (2026-11-28, 2026-11-29)
- **Original sound.** Remove voices (music and effects kept) where on-device voice removal runs,
  otherwise Lower to 15 % or Mute. (2026-11-20, 2026-12-03)
- **Speakers.** Find speakers suggests who says each line; grouping passed its bench, gender did not,
  so gender is the user's. A voice per speaker, pronouns checked against the speakers, the dub
  auditor flags and suggests only. (2026-11-30, 2026-12-03)
- **Quick Dub and Quick Subtitles.** Like Quick Recap: one confirm card, one approval, then a draft
  export, shown only where the run works end to end here. (2026-12-03)

## Burmese text and audio quality

- **Built-in Burmese fonts.** Pyidaungsu (confirmed free to use and share) and Noto Sans Myanmar ship
  with the app; exports use the app's fonts, never system fonts. (2026-11-14, 2026-12-04)
- **Caption rendering.** Burmese in exports goes through libass, with a Skia PNG overlay when libass
  is missing; never ffmpeg's `drawtext`. Why: `drawtext` breaks Burmese stacking. (2026-11-10)
- **Burmese text in the UI.** No fixed text heights, line height at least 1.5×, the fonts' own line
  height kept. (2026-11-21)
- **Lexicon.** Whole-word matching for every entry; "Also inside words" per entry. (2026-11-30)
- **Numbers as words.** Off by default, for new projects too. Why: the numbers gate failed.
  (2026-11-30, 2026-12-28)
- **Burmese lint and Fix flagged lines.** Lint warns and changes nothing; ✨ Fix flagged lines is one
  approved request whose suggestions are applied line by line. (2026-11-30)
- **AudioCheck.** One ffmpeg measuring pass and plain rules from one config file; shown as ✓ / ⚠ n.
  (2026-11-30)
- **Read back.** Takes are transcribed many to a request and compared on Burmese syllables; Read back
  all stays on. The smaller pick of takes failed its gate and was deleted. The 10 % / 25 % CER thresholds
  are kept for every voice. (2026-11-30, 2026-12-04, 2026-12-28)
- **Quality pre-flight.** Lint, numbers, AudioCheck and read back appear as export warnings with their
  lines. (2026-11-30)

## Interface

- **One Glass UI.** The same design system and composables on Android, Windows and Linux; layouts by
  width (phone, medium with a rail, wide with side panes). (2026-11-21, glass look 2026-11-22)
- **Navigation.** Home, Projects, Library, Jobs and Settings. (2026-11-13)
- **Hierarchy and status.** One primary action per area, never a destructive one; the main action in
  the sticky action bar; status is tone, icon and word, never colour alone. (2026-11-21)
- **Show state, not rules.** Explanations sit behind ⓘ, shortcuts behind ⌨; delete text first, ⓘ
  second; a warning only when it matters. (2026-11-30)
- **Home shows working tools only.** A tool that cannot run here has no tile. (2026-12-03)
- **App language.** English or Burmese, chosen in Settings, never from the OS locale, and never
  changing a project, voice or approval. (2026-11-16)
- **Icons.** Phosphor Icons 2.1, copied in as Compose vectors (sources in `tools/icons/`), no
  dependency. (2026-11-21)
- **Mockups set structure, not pixels.** Repo tokens win over mockup values. (2026-11-21)
- **Library layout.** The Library keeps one centred column on wide screens. (2026-11-22)
- **Closing during a render asks.** The computer app asks "Stop the render and close?" while a render runs
  or waits; otherwise it closes at once. (2026-12-28)
- **First tap on a background Image.** With no picture yet it opens the picker; cancelling keeps the
  background as it was. (2026-12-28)
- **No Music Video shot shortcuts.** Copy prompt and approve stay buttons; `Ctrl+C` / `A` shortcuts are not
  built. (2026-12-28)

## Jobs and rendering

- **One Jobs list.** Renders run on the render queue and AI batches on their own chain, both
  resumable; finished items are kept. (2026-11-13)
- **Preview before render.** Every tool can be watched before its render, placed exactly as the
  export. (2026-11-21)
- **Reference renders.** Every end-to-end test ends with a render measured and judged by AudioCheck.
  (2026-12-03)
- **Quick runs as one background job.** While a Quick Subtitles or Quick Dub run goes by itself, one
  foreground job holds the app in the foreground on Android, so each step's AI job and render start with the
  app in the background or the screen off; it ends when the run waits on the user, stops or ends. A run cut
  off mid-step goes on from that step when its project is opened. Gate: an API 31 emulator with the screen
  off finishes five steps in a row (`android-emulator`). (2026-12-11)
- **Expedited AI jobs.** Android AI jobs are asked for as expedited work (over quota: ordinary work), so a
  queued job waits less; a refused foreground start still pauses with Resume. (2026-12-28)

- **Config only VM work.** A Linux VM runs only heavy, unattended stages the app already has (transcribe,
  speak, render) from Config only packages; the phone stays where the owner translates, reviews and
  approves ([specs/vm-work.md](specs/vm-work.md)). Two-trip dub is the default; One-trip dub waits for
  On-device translate (gate deferred, not run, 2026-12-28). The VM is x64 Linux (the `.deb`), with 8 GB of
  memory when it runs My voice. The owner copies his My voice clip to the VM himself; a package never carries it. "Approve without review"
  exists only in One-trip dub, off by default and chosen per package. No "No Block" mode: `TOO_LONG` and
  the unsaved lock are never bypassed. The VM renders whenever it can download the video (the recorded
  link, a pasted link or the owner's file); otherwise the phone renders. (2026-12-14)

## On-device engines

- **sherpa-onnx 2.0.1.** The on-device engine (Apache-2.0) for speech, OCR runtime and separation on
  Android arm64, Windows and Linux; separation and OCR through its C API with JNA. (2026-12-03)
- **Models on demand.** On-device models are pinned in `config/models.json`, mirrored on the
  `models-1` prerelease and checked by SHA-256; nothing is bundled. (2026-12-02) New files reach the mirror through
  `.github/models-mirror.txt` and the Models mirror workflow, which checks each file's size and SHA-256 before the
  upload. (2026-12-11) The Model mirror's Sync workflow (`Alalkipgen/autoflow-models`) then copies every `models-1`
  file there with the same SHA-256, each Monday or by hand after a change; every file in `config/models.json` names its
  copy there as `mirror`, tried when the main link fails. (2026-12-13)
- **One ONNX Runtime.** Models run outside sherpa-onnx (PP-OCRv5, the Nara Mini voices) share one
  ONNX Runtime environment in the app (`SharedOrt`), loaded once. (2026-12-11)
- **Default only where the gate passed.** On-device speech and OCR for Chinese, voice removal for
  every language. (2026-12-03) Amended: a default also needs a download of at most 500 MB; a choice may be any
  size, ✅ when it passed or ⚠ below the bar with its floor met, and the verdicts live in `config/models.json`
  (On-device choices). (2026-12-11)
- **Engines.** sherpa-onnx in the app for everything on the device, and exactly one other engine family: llama.cpp,
  run as its own program like ffmpeg (`llama-tts`, ggml-org's release build b13171, one zip per system on
  `models-1`), only for voice cloning. Why: VoxCPM2 runs nowhere else, and a separate process keeps its 4–5 GB away
  from the app's memory and a crash out of the app. (2026-12-12)

## Captions

- **Caption Fit measures pixels.** Lines are broken by the caption font's own advance widths (`cmap` + `hmtx`),
  read once from the built-in fonts into a table in `:core` (`tools/caption-widths.py`, checked against the fonts by
  a test), with Myanmar stacks and kinzi at zero width and Pyidaungsu's widths for missing glyphs. Why: a character
  count gave 15 characters for both Short and Long in 9:16 and let large sizes run off the frame; the sum of advances
  is within 0.3 % of libass for plain text, and a table needs no font file, so phone, PC and `--render` break the same.
  Long = the safe width, Short = 65 % of it. (2026-12-07)
- **Caption Place is one block.** `CaptionLayout.block` places the whole caption (lines × the font's real line height,
  plus padding or outline) and keeps it inside the frame; the `.ass` (`\an5\pos`) and every preview use it. The box
  is one ASS drawing under the block, not libass's box per line. Why: the preview's one box and libass's per-line boxes
  (664 / 159 px) never matched, and only the centre was clamped. (2026-12-07)
- **Late suggested lyric times are kept.** A suggested lyric start past the song's end is not clamped, as
  that would change saved timings; only the storyboard split guards against it. (2026-12-28)
- **No bundled fallback fonts on Android; the phone's own are used.** The `.ass` draws characters Noto Sans Myanmar
  lacks in Pyidaungsu (`\fn` runs), installed beside the caption font. A character neither has (♪, Chinese, Japanese,
  emoji) is drawn from the first font that has it — Settings, built in, then the phone's `/system/fonts` — copied into
  `.cache/fonts` and named in its own `\fn` run (`FontFallback`); a character no font has stays in the caption font,
  and the burn is never stopped for it. Only outlines count: libass draws no colour bitmaps, and a named font it
  cannot load drops the whole line, so the phone's Noto Color Emoji is never named (emoji need an outline emoji font
  in Settings). Why: Android's ffmpeg has no fontconfig and drew ☐; stopping the burn lost songs (♪) and
  mixed-language lines, and bundling a CJK / emoji font would add tens of MB. (2026-12-07)

## Release and CI

- **Release build.** The APK is the release build (not debuggable, no R8 shrinking), signed with the stable
  key so it installs over earlier builds; CI checks the certificate. (2026-12-04)
- **Packages.** Android APK, Windows EXE (per-user, unsigned for v1.0.0) and a Linux `.deb`, each
  with a `.sha256`; the release job runs only after the owner's go. A free open-source certificate for
  Windows (SignPath Foundation) is release backlog. (2026-11-16, 2026-12-04, 2026-12-28)
- **Release notes and licences.** `.github/release-notes.md` is the release body;
  `docs/THIRD-PARTY.md` ships inside both apps. Desktop packages are GPL-3.0 because of VLCJ.
  (2026-12-04)
- **Release safety.** Only the `release` job may write (the workflow token is read-only elsewhere); it
  publishes `v0.*` (APK only) and `v1.*` (three packages), checks the tag's form and that every package
  carries the tag's version. A release APK without the stable key fails instead of falling back to the debug
  key. Why: an audit found that the `android` job could publish a `v0.*` APK with a write token and a
  debug-signed APK, and a tag could publish packages of another version. (2026-12-06)
- **CI.** Every push runs the label check; a push that changes more than docs also runs the checks and
  builds the APK and the desktop packages (`tools/ci-docs-only.py`; a tag always does). Live AI tests
  run only by hand with a token cap. Why docs only skip: a one-line docs change ran every job on Linux,
  Windows and Android, and `[skip ci]` also skipped the label check. Tests always run in CI, never restored
  from the Gradle cache; Android lint and unit tests run once, in `android`; a newer push cancels the branch's
  older run. Why: a Windows run restored its test results from the cache and was green in under 2 minutes,
  and `check` repeated the `android` job's lint and tests. CI runs the `:ui` test classes in parallel JVMs,
  three in `check` (`--max-workers=4`) and two on Windows; local runs keep one. Why: `:ui:desktopTest` took 84
  of the 88 minutes of `check` one class at a time and 45 in two JVMs; on Windows two JVMs made each class ~34%
  slower and saved only ~5 minutes. (2026-11-11, 2026-11-30, 2026-12-05, 2026-12-06)
- **Runner apt sources.** When a runner comes up with empty Ubuntu apt sources
  ([actions/runner-images#15501](https://github.com/actions/runner-images/issues/15501)), CI writes them
  again before installing (`tools/ci-apt-sources.sh`). Why: retrying the install cannot find a package
  apt has no source for; two `main` runs failed that way. (2026-12-11)
- **Source bundle mirror.** The desktop source bundle fetches its pinned VLCJ/JNA source jars from
  Maven Central, then from Google's Maven Central mirror; the pinned SHA-256 decides either way
  (`tools/desktop-source-bundle.sh`). Why: Maven Central answered a runner with HTTP 429 four times
  and failed `linux-deb` on `main`. (2026-12-11)
- **Crash log.** On Windows and Linux an error nothing caught is written to
  `~/.autoflow/logs/crash-<time>.txt` (the newest 10 kept) before Compose's error box. Why: a crash
  on Windows left no stack trace to read. (2026-12-04)
- **Download Page.** GitHub Pages of this repository (`https://alalkipgen.github.io/Auto-Flow/`), built
  from the release's own packages by the `pages` job right after `release`, with `latest.json` for the
  app. `release` writes the repository and `pages` writes only Pages; no other job writes. (2026-12-13)
- **Desktop source on the release.** `AutoFlow-<version>-desktop-source.zip` and its `.sha256` are release
  assets beside the packages. (2026-12-13)
- **Live checks never block.** Site lookups and today's YouTube player are checked weekly and by hand in
  `link-live.yml`; merges depend only on saved site answers and offline solver vectors. (2026-12-13)
- **Model mirror.** Every `models-1` file is also on the `models-1` release of
  `Alalkipgen/autoflow-models`, a separate repository; a model file's `mirror` there is tried when its `url`
  fails, with the same SHA-256. Why: a takedown of this repository must not stop on-device features.
  (2026-12-13)
- **v1.0.2 scope.** The fixes and the items under "Also in v1.0.2" in PLAN.md, released together
  as v1.0.2 when all are done. Voice cloning, on-device Burmese TTS and link import stay out.
  (2026-12-05) Amended: on-device Burmese TTS (Nara Mini) and voice cloning (My voice, an opt-in choice) are in;
  link import stays out. (2026-12-12) Link import, the Download Page and updates come in v1.1.0 (PLAN.md).
  (2026-12-13)
- **Speech model per language.** A speech model's `kind` in `config/models.json` names its sherpa-onnx
  family (blank = SenseVoice, `nemo-transducer`, `nemo-ctc`, `omnilingual-ctc`). The transcriber for a
  language is the first speech model whose gate lists it, else the first speech model, so English can
  use Parakeet and Burmese an omnilingual CTC model while the rest keep SenseVoice. (2026-12-11) A language with
  more than one offered speech model shows each as its own chip (see "Speech choices per language"); the one the
  user picks is the one downloaded, judged and heard with. (2026-12-12)
- **Lines start at the first token.** An on-device line starts no earlier than its first token's time; the padded
  VAD edge alone started lines up to a second early (SenseVoice timing went to 25 / 25 in en, zh, ja and ko).
  (2026-12-11)
- **Long reads, short lines.** A NeMo transducer reads up to 20 s of speech at once and a line over 8 s is split
  at its token times: after a sentence end, else a comma, else the longest silence between tokens. Cut at 8 s it
  lost the words at the cut. (2026-12-11)
- **English speech: Parakeet.** Parakeet TDT 0.6B v2 passed the English gate (4.7 % WER against 5.3 %, timing 24 /
  25, no text on silence or music, 60 min without a crash), so English hears with it; at 661 MB it is a choice
  after Gemini, not the default. Where two speech models list a language, the better verdict wins. (2026-12-11)
- **Device fit before a download.** An on-device download card says how its models fit this device: RAM
  against the highest peak its models measured in their gate (`peakRamMb` in `config/models.json`) — fits at
  1.5 × or more, may be slow between 1 and 1.5 × or below 4 cores, not enough memory below 1 × — and free space
  for the files + 20 %. Not enough memory or space turns Download off; an unmeasured peak is not judged.
  A phone keeps 1.5–2.5 GB of its RAM for the system, so on Android the bars move up: fits at 2 × the peak, may be
  slow from 1.5 ×, not enough memory below 1.5 ×. Once the models are here, a phone whose memory free right now
  (the system's available memory) is below the peak gets a note on the card to close other apps before a long run;
  it never turns anything off, since that figure moves from second to second. (2026-12-12)
  Settings → Models → On-device models lists each model with its size and Remove (asked once more with the
  size); the card that uses a removed model offers its download again. The engines use two cores fewer than the
  device has, 2 … 4 threads; every gate measured its model with that default, so the config holds no count per
  model. (2026-12-11)
- **A model that cannot run.** A downloaded on-device model that fails to load or run (a broken file, too little
  memory, an engine error) stops its step with "The on-device model could not run: …", said in plain words: a
  transcription or subtitle read offers AI (Gemini) on its card, a voice offers an Edge or Gemini voice, and Resume
  tries again. Nothing switches to a paid engine or another voice by itself. Settings → About names the on-device
  models the build offers ("powered by …"), each once, a voice by its family. (2026-12-12)
- **Burmese speech gate clips.** FLEURS `my_mm` test (25) and OpenSLR 80 (25, crowd-sourced Burmese, CC BY-SA
  4.0) stand in for own clips; Burmese is scored by syllable after Read back's normaliser. Nara SAR is pinned with
  no verdict, so it is not offered until its gate passes. (2026-12-11)
- **Burmese speech: Nara SAR by default.** Nara SAR passed the Burmese gate (6.9 % syllable error against
  Gemini's 14.6 %, timing 49 / 50, no text on silence or music, 60 min without a crash) and downloads 366 MB, so
  it is the default for Burmese speech; Gemini stays a choice. Its gate lists Burmese only; English is not
  gated. (2026-12-11)
- **Burmese word timing from Nara SAR.** A Burmese take without Edge's word boundaries is timed by the tokens Nara
  SAR hears in it when the model is downloaded, before the pauses: 30 / 36 ms from Edge's own times against the
  pauses' 67 / 90 ms (Thiha / Nilar, Voice Bench). Heard once and kept as `<take>.words.json`. (2026-12-11)
- **Offline Read back with Nara SAR.** With the model downloaded, a Burmese take whose text has no number is read
  back on the device, free and without the cost card, and compared by sound (sound-alike initials and finals count
  as the same); a take with a number goes to Gemini. On the Voice Bench takes it flagged 0 of 48 good takes against
  Gemini's 4 and every mismatched pair; the spelling compare flagged 16, so it is not used for what the device
  heard. (2026-12-11)
- **Speech choices per language.** The speech models whose gate lists a language are offered for it smallest
  download first, at most three, beside Gemini: "On this device · Light / Best" for two, "Light / Balanced / Best"
  for three, each with its size, and "Less accurate" on a model below the bar. The default chip comes before
  Gemini, the others after it (pass before below); the picked model is what the card downloads, judges for this
  device and hears with, and a new language goes back to its own model. (2026-12-12)
  A gate offers at most three per language and platform, and a repo test holds the shipped list to that; should a
  list ever offer more, the three kept are the best verdicts, then the lowest measured error — never simply the
  smallest downloads, which would drop the most accurate model without a word. (2026-12-12)
- **Chinese and Korean speech: Qwen3-ASR 0.6B as a choice.** Qwen3-ASR 0.6B (int8, 987 MB, peak 2.5 GB) read
  Chinese at 7.2 % CER against Gemini's 7.9 % (bar 10.9 %, timing 25 / 25) and Korean at 5.9 % against the bar
  5.8 % (Gemini 2.8 %), so it is the "Best" choice for Chinese and a "Less accurate" choice for Korean, both after
  SenseVoice. English (5.1 % WER) and Japanese (12.7 %) are not offered: Parakeet (4.7 %, 661 MB) and SenseVoice
  (8.8 %, 239 MB) are more accurate and smaller. No text on silence or music, 60 min without a crash
  ([perf/on-device-asr-qwen3.md](perf/on-device-asr-qwen3.md)). (2026-12-12)
- **Detail sheet.** The ⓘ of an on-device card opens each gated model's Detail sheet, plain words first: Accuracy
  (per language "about N in 100 words / characters / syllables wrong", the bar and Gemini, ✅ or ⚠ with "Results may
  be wrong — check before you use it" and why — more mistakes than the bar allows, line timing less exact (under 9 in
  10 lines start within 0.3 s), or both; no reason line when neither shows in the score — a bar with the measured error, the bar's line and a Gemini dot, timing within
  0.3 s next to Gemini's, the test set), Needs (download, peak memory, free storage = download + 20 %, 64-bit,
  offline, free), This device (the fit check), Speed (minutes for 10 minutes on a 4-core GitHub runner; then the phone line: the
  figures once measured, else "Not tested on a phone yet", or "Computers only" over 3 GB), How we measured (the
  `docs/perf` page) and the credit ("Powered by" the model's name, source and licence). Every figure comes from the
  model's entry in `config/models.json` (`bench`: `test`, `clips`, `timed`, `lines`, `geminiTimed`, and a cloned
  voice's `match` and `matchBar`; `minutesPer10Min`, `report`, `source`, `license`; `phone`: `device`,
  `minutesPer10Min`, `peakRamMb`); a missing figure hides its line. A choice that passed is labeled "Bigger / slower", one below the bar "Less
  accurate". (2026-12-12)
- **Auto points to on-device speech.** On-device speech hears only a named language, so when the language is
  "Find out" (Auto) and a named language has on-device speech, Transcribe and Quick runs say "Pick the video's
  language to use on-device speech." under the language chips. Why: on Auto the free choice is hidden, and nothing
  else says how to get it. (2026-12-12)
- **Platform split by memory.** Android lists an on-device model only when the peak memory its gate measured
  (`peakRamMb`) is at most 3 GB (`OnDeviceModel.ANDROID_MAX_PEAK_MB`); Desktop lists every model. The split is made
  once, when the config loads, so a heavier model is never shown, downloaded or picked on Android; every device then
  gets the fit check. Why: a phone that has to swap a 4–5 GB model crashes or stalls, and the owner wants the big
  models on the PC. (2026-12-12)
- **Try the first 2 minutes.** With on-device speech picked on the Transcribe card and its model downloaded, "Try
  the first 2 minutes" hears 0:00–2:00 of the video with that model: the first 8 lines with their times, then how
  many more, or "No speech heard"; no job, nothing saved, nothing sent, and a change of language, way or model clears
  it. Why: a gate score is an average over a test set; the user's own video says in seconds whether a choice suits it
  before a long run. (2026-12-12)
- **Qwen3-ASR 1.7B as the Best choice, Desktop only.** Our int8 export of Qwen3-ASR 1.7B (2.35 GB) loads in
  sherpa-onnx 2.0.1 and heard the 20 dev clips as the original model did (11.0 % against 11.1 %). Its gate: Chinese
  6.9 % CER (Gemini 9.8 %), Japanese 5.8 % (bar 6.3 %, timing 23 / 25) and Korean 5.1 % (bar 5.7 %) passed; English
  3.2 % WER is within the bar but 20 / 25 lines were timed within 0.3 s, so it is a labeled choice. No text on
  silence or music, 60 min without a crash at a peak of 4.75 GB — Desktop only. Whisper Large-v3, its fallback, is
  not needed ([perf/on-device-asr-qwen3.md](perf/on-device-asr-qwen3.md)). (2026-12-12)
- **Thai, Hindi and Cantonese speech on the device.** Cantonese joins the transcript languages with Qwen3-ASR 0.6B
  as a passed choice (14.0 % CER against Gemini's 13.1 %, bar 16.1 %, timing 50 / 50); SenseVoice (35.2 %) failed.
  Thai gets Qwen3-ASR 0.6B (16.8 %) on Android and Desktop and the 1.7B (10.9 %) on Desktop, both "Less accurate"
  (bar 10.2 %, Gemini 7.2 %; 43 / 50 lines timed within 0.3 s). Hindi gets the 1.7B (15.2 % WER, bar 10.6 %) on
  Desktop only; the 0.6B (25.4 %) failed, so Android keeps Gemini for Hindi until a smaller model passes. omniASR CTC
  300M failed Thai and Hindi on accuracy and script, and Nara SAR is not offered for English (25.4 % WER, Parakeet
  4.7 %) ([perf/on-device-asr-gaps.md](perf/on-device-asr-gaps.md)). (2026-12-12)
- **Whisper Small is not offered.** The one more model tried for Thai and Hindi (Hindi has no Android model) failed
  both: 27.6 % CER on Thai (floor 21.8 %) and 91.9 % WER on Hindi (floor 24.2 %, loops on one word); Android keeps
  Gemini for Hindi ([perf/on-device-asr-gaps.md](perf/on-device-asr-gaps.md)). (2026-12-13)
- **Language hint for Thai and Hindi only.** Qwen3-ASR is told the language before it hears Thai or Hindi (fewer
  wrong characters and words on the same clips); Cantonese, Chinese, Japanese and Korean are heard without one, where
  the hint did not help. (2026-12-12)
- **Voice cloning is an opt-in choice.** My voice clones a Burmese voice from the user's own clip with VoxCPM2
  (Q4_K_M + Q8_0 mmproj) on llama.cpp. Its gate ended at the floor after one fix round (5.7 % syllable error against
  a bar of 4.6 % on one reference voice, the other 2.4 %; AudioCheck clean once levelled; voice match 0.78 / 0.75
  against bars of 0.49 / 0.52), and it peaks at 4.3–5.2 GB, so it is a ⚠ choice after the other on-device voices,
  Desktop only, never a default and never picked by itself. Nothing starts before the consent switch ("This is my
  voice, or I have permission to use it."); the reference clip (10–30 s) and every take stay on the device, Remove
  deletes the clip (takes already made stay in their jobs), and the card and its Detail sheet say the size, memory and speed
  ([perf/voice-clone.md](perf/voice-clone.md)). (2026-12-12)
- **My voice shows an example first.** Before the user gives a clip, the My voice card plays one take the clone gate
  made from an OpenSLR 80 speaker (5903, Voice Bench lines 1 and 5, peak at −3 dBFS, 365 KB on `models-1`), labeled as a voice cloned from
  another speaker and not the user's, with the corpus and its CC BY-SA 4.0 licence; it stays after the 2.2 GB download,
  since the user still has to judge before giving a clip. A take of the user's own voice cannot exist before the clip.
  (2026-12-13)
- **Howard does not replace VoxCPM2; Android gets VoxCPM2 as a guarded opt-in.** Howard 0.6B on qwentts.cpp, the one
  other clone engine allowed, failed after its fix round: it sounds like the reference (voice match 0.59 / 0.74, bars
  0.49 / 0.52) and peaks at 2.2 GB, but one voice reads back at 20.4 % (bar 7.8 %), its takes start with up to 5 s of
  silence (AudioCheck 14 and 5 against 1), and it takes 131 min per 10 min of speech on the faster arm64 build,
  outside the speed guard of 120. VoxCPM2's short settings stay above 3 GB (4.0 GB on that build, 76 min), so the owner's choice applies:
  VoxCPM2 with the short settings on phones with 8 GB of memory and dot-product instructions only, shown in a release
  only after the 10-minute script completes on a real phone; Desktop keeps VoxCPM2 as it is
  ([perf/voice-clone.md](perf/voice-clone.md)). (2026-12-13)
- **Quick runs never auto-pick a choice.** A Quick run starts on a default only — the language's own speech model
  and, for Quick Dub, the default voice once downloaded (else Edge, else Gemini); a choice (pass or below, My voice
  included) is used only when the user picked it. (2026-12-12)
