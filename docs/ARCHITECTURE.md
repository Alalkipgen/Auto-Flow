# Architecture

How Auto Flow is built: principles, modules, project data, the AI layer, rendering, jobs and
on-device engines. Feature names follow [GLOSSARY.md](GLOSSARY.md); the reasons are in
[DECISIONS.md](DECISIONS.md).

## Principles

1. **A project is a folder.** The truth is `project.json` and the immutable `artifacts/`. No hidden
   database; the project index `~/.autoflow/projects.json` is a rebuildable list.
2. **Specs are the truth, prompts are compiled.** A Music Video shot is a structured `ShotSpec`
   (`…My` fields for people, `…En` fields for models) compiled into a `PromptIR` and then a model
   prompt. A recap is a story of blocks.
3. **Approval is domain logic.** `WorkflowRules` and the other rules in `:core` decide what may
   happen; the UI only shows it.
4. **Stale is computed, not stored.** Every generated artifact records what it was made from; stale
   means a recorded input no longer matches. No cascading updates.
5. **Every platform renders.** Android, Windows and Linux share the render compiler and run ffmpeg.
6. **Every test runs with fakes.** Development and CI need no network and no key; the app itself always
   uses the real services (Gemini, Chatbox AI, Edge or Manual AI).
7. **Video is manual.** Google Flow has no API; the app prepares, tracks and takes back.

## Modules

```
:core         model · project I/O · ArtifactStore · WorkflowRules · PromptCompiler · ShotSplitter ·
              recap, subtitles, dubbing, voice, watch, quality, text, library and lyrics rules
:ai           provider interfaces · Gemini, Chatbox AI, Edge and Manual providers · test fakes ·
              CapabilityRouter · prompts · validate / repair · read back · speakers · watch passes
:media        RenderGraph → ffmpeg compiler · ffmpeg runner with progress · probe · frame grab ·
              audio measuring · OCR sheets · watch proxy · playback (VLCJ on desktop, ExoPlayer on Android)
:platform     JvmFs (the :core FileSystem on java.nio) · secure storage · app folders · backup ·
              render packages · file share · on-device engines (jvmShared: sherpa-onnx, ONNX Runtime C API)
:ui           Compose Multiplatform screens and models, shared by every platform
:app-desktop  Windows and Linux entry, `--render` headless render, EXE and .deb packaging
:app-android  Android entry, bundled ffmpeg, share-sheet receiver, WorkManager workers, Self-test
```

Dependencies: `app-* → ui → (core, ai, media, platform)`; `ai → core`; `media → core`;
`platform → core`. `:core` depends on nothing but kotlinx. Shared code is in `commonMain`;
platform code uses `expect` / `actual` only in `:media` and `:platform`.

## Project format

```
<Name>.autoflow/
├─ project.json     manifest
├─ source/          the user's inputs: song, lyrics, movie, video
├─ artifacts/       immutable, write-once, content-hash named
├─ inbox/           drop zone for Flow downloads and shared files
├─ exports/         rendered videos, audio, .srt, render packages
├─ packages/        shot packages and batch sheets for Flow
└─ .cache/          proxies, thumbnails, beats, script drafts, audio checks, read back (safe to delete)
```

- **Artifacts.** `<kind>_<first 12 hex of sha256>.<ext>` with a sidecar `<kind>_<hash12>.meta.json`
  (inputs, provider, model, time). The list is rebuilt by scanning the sidecars; identical bytes give
  the same ID. Kinds: `an` analysis · `sb` storyboard · `sp` shot spec · `pr` compiled prompt · `im`
  image · `vd` video · `au` audio · `tx` lyric timings · `rg` render graph · `rs` recap script ·
  `st` subtitle document · `bl` beat ledger.
- **`project.json`.** `schemaVersion`, `id`, `name`, `mode` (`MUSIC_VIDEO`, `MOVIE_RECAP`,
  `SUBTITLES`, `VOICE_AUDIO`, `DUBBING`), `settings`, `globalStyle`, `characters`, then the mode's
  data: `shots` and storyboards (Music Video), `recap`, `subtitles`, `voice`, `dubbing`. New optional
  fields are not written while unset.
- **Writes.** Serialize → `project.json.tmp` → fsync → rename, keeping `project.json.bak`. A save
  based on an older revision is refused (`CoreResult`), never merged.
- **Library.** `library.json` in the app's `library/` folder is written the same way, keeping the
  readable file it replaces as `library.json.bak`. A `library.json` that cannot be read is never
  replaced: the Library shows empty with a warning, saves are refused, and only Restore the last good
  copy or Start a new Library changes it, keeping the damaged file as `library.json.damaged-<time>`.
- **Migration.** A `schemaVersion` bump needs a migration in `:core` with a test that loads an old
  fixture. A recap v1 project is migrated to story blocks with its v1 copy kept.
- **Deletion.** A live project never deletes an artifact. Only Delete permanently, after Remove and
  an explicit confirmation, deletes a project folder. It is refused as busy while a render of the
  project is queued or running, on every platform.

## Workflow, approval and stale

Music Video steps: Input → Storyboard → Prompts → References → Flow video → Assembly. The gates are
pure functions in `WorkflowRules`: a prompt needs an approved spec, a reference needs an approved,
fresh prompt, a handoff needs a chosen reference, a render needs at least one accepted video (missing
shots render as placeholder cards).

```
staleSpec   = spec.inputs.storyboard != currentStoryboard
stalePrompt = prompt.inputs.spec != shot.spec || inputs.globalStyle != globalStyle.hash
              || inputs.characters != hash of the characters the shot uses
staleRef    = ref.inputs.promptIr != shot.promptIr
staleVideo  = video.inputs.promptIr != shot.promptIr || inputs.ref != shot.chosenRef
```

A comparison applies only when the input was recorded; user-provided files are never stale. Stale
never blocks viewing or export; it blocks later generation and shows an amber badge. Movie Recap,
Subtitles and Dubbing follow the same pattern: a take records its speech text and voice lock, a
translation records the text it came from, a script records the beat ledger it was written from.

## AI layer

```kotlin
interface TextProvider       { suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> }
interface ImageProvider      { suspend fun image(prompt: String, ratio: Ratio, refImages: List<ByteArray>): AiResult<ByteArray> }
interface TtsProvider        { suspend fun speak(text: String, voice: VoiceRef, lang: String, style: String?): AiResult<ByteArray> }
interface TranscribeProvider { suspend fun transcribe(audio: ByteArray, lang: String, mime: String, lines: List<String>): AiResult<Transcript> }
sealed interface AiResult<T> // Ok(value, usage) · RateLimited(retryAfterMs) · Failed(code, msg) · Deferred(instruction)
```

- **Capability router.** `CapabilityRouter` maps each kind of work (text, transcribe, OCR, watch,
  TTS, image) to an engine — Gemini, Chatbox AI, Edge, Manual or on-device — from Settings on
  every call. `ProviderRegistry` asks it.
- **Gemini.** REST through Ktor with the key from secure storage and structured JSON output. Each task
  tries the `candidates` of `config/models.json` in order: backoff on 500 / 503, on 429 only with a
  short retry delay, 180 s per attempt (90 s for a subtitle sheet's OCR and the key test), Cancel on every running call. A cut-off answer is never
  retried; the caller splits the work. A timeout or a connection lost half way ends the call with
  `timeout` / `network` and the job pauses, without the next model; a request that never left the
  device (`NetworkFailure`: no name lookup, refused, no route) is asked again on the same model and
  key twice, with backoff, first. The job card then says to reconnect and Resume. Usage is counted per model per day in `~/.autoflow/usage.json`:
  every request that left the device, with its prompt, answer, thinking and cached tokens (Transcribe and Gemini voices
  too); a request refused before it was sent (no connection) is not counted.
- **Gemini keys.** Up to five keys (`gemini.apiKey`, `gemini.apiKey.2` … `.5` in secure storage), read in one go
  (`SecureStorage.getAll`) once per request, not once per key and attempt.
  `GeminiKeys` keeps which key is at its daily limit, refused (a failed authentication, until that key
  is saved again) or without free quota for a model (until midnight Pacific), saved in `gemini-marks.json`
  (`GeminiMarksStore`: each slot with the first 16 hex characters of its key's SHA-256, never the key;
  atomic writes, a corrupt or unknown file starts clean), and, for the session only, which model is
  cooling on which key after a per-minute 429: the next call asks another key first and waits for the
  first one free only when all are cooling. `ModelChain`
  tries every key on the first model before the next model: a 429 whose `QuotaFailure` names a
  PerDay quota, or one that is still there after a minute's wait in all, moves to the next key; a
  per-minute 429 that asks for more than 10 s (`RetryPolicy.moveOnAfterMs`) moves at once when a
  later key is still free for that model (a 429 is not billed; the last free key waits); a 403
  that is not a key error (the key may not do this work) moves to the next key and skips that key
  for the rest of the call; a 404 moves to the next model at once. A job's work stays on one key
  (`PinnedKey`); `RpmPacers` pace per
  key, usage is counted per key and model, and Watch's `upload.json` keeps the key's slot (never the
  key), so another key uploads the video again. An upload chunk refused for its key ends the upload at once; a 400 at
  the offset the File API already has ends it without the wait, and one at another offset goes on from the API's
  count. `upload.json` is written only when what it says changed. A Watch job whose key is at its daily limit, not
  accepted (401) or not allowed (403, remembered for Watch for the session) pauses and says Resume
  uploads the video again with the next free key (`WatchLedgerJob.keySwitch`). The key test
  (Settings → Test, Check everything) ends at a per-minute 429 instead of waiting
  (`RetryPolicy.limitEndsCall`): the key was accepted, the row says it is busy. Every key at its daily limit pauses the job until
  midnight Pacific (`PacificTime`: UTC−8, UTC−7 in US daylight saving time), which is also when the
  usage day turns.
- **Chatbox AI.** The same providers over an OpenAI-compatible wire (`ChatCompletionsWire`) for text
  and transcription; model and effort from Settings, then the config chain. Burned-in subtitles,
  Watch and Gemini voices always use the Gemini key; Settings says so behind the Chatbox AI card's ⓘ
  and warns while Chatbox AI is chosen without a Gemini key. Errors: a missing or refused model goes
  to the next model, too long for the context window stops (`too_big`), a rate limit is waited for,
  used-up points stop (`no_points`); the Chatbox AI text and Transcribe chains each keep their own
  `RetiredModels`, and "does not support audio" (`no_audio`) moves a model last in the Transcribe chain only.
  An effort or JSON mode a model refuses (HTTP 400 or 422) is left out of that model's requests for the rest of
  the session, so it costs one extra request per session, not one per call.
- **Edge voices.** `EdgeTtsProvider` over Microsoft's read-aloud WebSocket with a rotating token, no
  key, 20 requests a minute. A turn lost to a timeout, a dropped connection or a 5xx is asked once more on a new
  connection after 0.5–1.5 s; a refusal is not.
- **Manual AI.** `ManualTextProvider` / `ManualRun`: the exact request is shown to copy, the pasted
  answer goes through the same checks. `ManualImageProvider` does the same for reference images.
- **Translate with a chat app.** `ChatTranslate` (`:core`, pure): Translate's own lines out as
  `.srt` (numbered from 1, time order, optionally a part by time); the chat app's answer is read
  through its habits (code fence, talk, `→`, no hours, Myanmar digits) and refused whole when the
  count, a number or a time differs (the first cue named). Each line is checked as the text service
  checks it, plus Zawgyi and "not Burmese"; good lines go in with `SubtitleTranslate.apply`.
  `ChatTranslateModel` (`:ui`) writes the file to `exports/`, keeps what went out in
  `subtitles.chat` (so it travels in packages) and checks the answer against exactly those lines;
  Fill saves one new version through `SubtitleVersions.save` (the Dub script approval as after an
  edit) and clears the wait. `ChatTranslate.instructions` turns the text service's rule pack (style,
  names, story memory, who speaks to whom, a dub line's room to the next start) into plain words.
- **Validate and repair.** Every ID-keyed answer is checked (each asked ID once, nothing unknown) and
  repaired once; a part that still fails fails alone.
- **Model config.** `config/models.json` holds model names, candidates, limits, costs, voices, the
  on-device models and Watch settings. The app reads the repository's copy at most once a day and
  uses it only when it passes its checks (`RemoteModelConfig`: known hosts only, no key, and the
  Chatbox AI and Edge endpoints only on their own hosts, since a key or token goes with them); a
  link is read the way the HTTP client reads it, so one with a user name, password, `@`, `\`, a
  space or another port is refused rather than matched on its text. A model that answers "not
  available" goes last for the session.
- **Prompts.** System texts live in `:ai` and word for word in `docs/prompts/` (one file per prompt,
  checked by tests).

## Rendering

```kotlin
data class RenderGraph(val clips: List<Clip>, val audio: AudioTrack?, val overlays: List<Overlay>, val output: Output,
                       val voice: VoiceTrack? = null, val looks: List<Look> = emptyList())
```

- One `ffmpeg -filter_complex` command per render (`RenderCompiler`, `LayerCompiler`): clips scaled
  and padded to the output, `xfade` crossfades, Looks before scaling, layers in order, `amix` /
  `adelay` for voice, music and the original sound. Generated pictures and silence are source filters
  inside the graph.
- **Frame-exact cuts.** Timeline zero is the source's first video frame. Clip *k* covers output frames
  `round(start × fps)` until `round(end × fps)` (`RenderCompiler.frameAt`): `tpad` holds the last frame, `fps`
  puts the picture on the output grid and `trim=end_frame` cuts the exact count; a crossfade's `xfade` offset is
  its first frame. Sound is placed in ms, so it never drifts from the picture by more than half a frame.
  A held clip (Freeze frame, `Clip.sourceDurationMs`) reads only its played length (`-t`, then
  `trim=duration` on the picture so a longer sound read never adds picture), `tpad` clones its last frame to the
  clip's frame count, and its own sound ends with an 80 ms `afade` and `apad` silence.
- **Source sound alignment.** The probe reads each stream's `start_time`; `audioLeadMs` = audio start − video
  start is saved with the source. Every command that decodes a source video's sound (`SourceSound`) puts
  `-itsoffset` before the input when the sound starts first (the input's times become the picture's) and
  `aresample=async=1:first_pts=0` first on the sound (a late start padded with silence, anything before zero
  dropped); lengths are cut on the output side, because an input's `-t` counts each stream from its own start.
  An MPEG-TS/PS source (`format_name` `mpegts` / `mpeg`, often saved as `.mp4`) loses a late sound's lead in any
  command that reads only its sound, so `ProjectSession.settleMovie` rewraps it right after the copy as
  `source/movie.mkv` (`SourceSound.rewrapArgs`: the first picture and every sound copied, else the sound as FLAC,
  which Blu-ray PCM needs); when neither works, or the disk cannot hold the rewrap, the import is refused and
  nothing stays in `source/`. `PauseFinder` reads with the lead too. `SourceSound.packageArgs` writes the sound
  for Sound in package: 16 kHz mono FLAC whose zero is the picture's, so it is read with lead 0.
- **Sync check.** Each finished render, dub export and burned-subtitle video is read back with ffprobe
  (`MediaProbe.streams`, `SyncCheck`): the picture must have `round(total × fps)` ±1 frames, the sound must last
  the total ±1 frame and start within 2 frames of the picture. The result goes into `<name>.result.json`
  (`RenderResult.syncCheck`); a failed check is an amber notice under the finished video, and the export is never
  blocked.
- **Drift probes** (`DriftProbe`, run by `RenderJobRunner` after the Sync check) look inside the video: for a
  render, the cuts nearest 25 / 50 / 75 / 100 % — the frame one after each cut is made by the export compiler
  (as Exact Frame), shrunk to 64×36 gray and found among the output's frames ±6 around it (the cut itself, else the
  one clearly nearest frame); for a dub, 2 s of the output's sound is cross-correlated with the source's own
  (`MediaTaskJob.syncSource`, only while the original is heard). The largest drift is `syncCheck.maxDriftMs`;
  more than 2 frames warns. A weak match is "cannot tell", never a failure; the last point is always probed and the
  others only while the probes have taken under 5 % of the render's time; scratch files in `.cache/sync-probe`.
- **Burmese text** goes through libass (`.ass` with the app's fonts, sizes matched to the Compose
  preview); a Skia PNG overlay when the ffmpeg build lacks libass; never `drawtext`.
- **Presets.** Preview: short side 540 px, `ultrafast`. Export: 1080 px, `libx264 -crf 18 -preset
  slow`, AAC 192k. Each render writes `exports/<name>.mp4` and its render graph.
- **Preview = export.** The live preview and the Output frame painter use the export's own placement
  functions; Exact Frame renders one frame through the real export path.
- **Android** runs the bundled `libffmpeg.so` / `libffprobe.so` from the native library folder;
  desktop finds ffmpeg on the system or in Settings.

## Jobs

- **Render queue.** Renders and media tasks (voice removal, Save clip, m4a) run one at a time with
  progress and Cancel; on Android as WorkManager foreground work (`RenderWorker`). Closing the
  computer app stops its render (the unfinished file is removed) and its AI jobs, which go on at the
  next start. `RenderJobs` marks a render that began (`.started`); when WorkManager stops the worker
  (battery saver, the user) its stop reason is kept (`.stopped`, `RenderStops`) and the rerun
  WorkManager starts ends at once with it. A stop at Android 15's 6 hours in 24 pauses it instead
  (`.paused`): a notification says "Paused by Android's 6-hour background limit", and the rerun asks
  for the foreground every 10 s and renders once the app is opened, keeping what was made. A render cut off by the
  app being killed ends the same way: never a second render, no part file left. A screen follows its render
  by the id the queue gave it; a render outlives the screen, not the app's process, so there is nothing to
  follow again after a restart. A tool's timeout
  leaves out the time the computer slept. The foreground check looks a few times
  (`ForegroundCheck`), as some phones list the service late.
- **Quick runs in the background.** Android 12+ starts no foreground work while the app is in the
  background, so a Quick run waits before its next step (`QuickPresence`): the card says why, a
  notification names the step and opens the project (`ProjectOpenRequests`), and Continue goes on;
  a step that has started keeps running. The computer never waits.
- **AI jobs.** Long AI work is an `AiJob` (Speak all, Transcribe, Write script, Watch, Find speakers,
  Read burned-in subtitles, Translate, Quick runs …) stored in the project or app folder, run by
  `DesktopAiJobRunner` or Android's `AiWorker`, paced by `RpmPacer`. A job resumes with its remaining
  items; finished items are kept and never sent again. When Android will not start a queued job in the
  background, or stops one at its 6-hour background limit, `AiWorker` pauses it with the reason (and a
  notification for the limit); it continues by itself when the app opens (`ContinueOnOpen`), or with Resume.
  Any job that is not done can be cancelled, a paused one too; removing a finished or paused job from history
  keeps only an id tombstone, so no later save, resume or continue-on-open brings it back.
- **Run budget.** A confirm card shows requests and ≈ tokens before every paid run. Text runs (Write
  script, Translate, Storyboard) count the prompts they would send (`RecapScriptGenerator.estimate`,
  `StoryboardGenerator.estimate`) and Gemini voices the speech of each line (`CostEstimate.speech`); the
  rates are the `cost` block of `config/models.json` (`LocalCostRates` in the UI). Edge voices and Manual
  AI show none: nothing is sent to Gemini. US dollar hints use the `prices` block (published paid-tier
  rates per model, `ModelPrices`): the dub length card prices each stage on its own, Gemini voices at their
  voice model's rate (text in, audio out), which is several times a text model's. Settings → AI's cap (`aiBudgetTokensPerRun`, off by default) is
  checked twice, the same way on every platform (`BudgetCheck` in `:core`):
  - **At Start**, on the whole run's high end (`BudgetCheck.start`): every paid confirm card
    (`LocalRunBudget`, `RunBudgetOver`) says when the run passes the cap and keeps Start off, and the
    step's model refuses it too (`RunBudget.refuses`), so a Start that skips the card (Quick runs,
    Re-voice) sends nothing either.
  - **Before each job item**, in `AiJobExecutor`: a job started under a cap carries it
    (`AiJob.limitTokens`) with one item's high end (`itemHighTokens`, the run's share rounded up, or
    the longest line for voices). Before each item it checks the tokens used so far
    (`budgetUsedTokens`: each answered item's reported tokens, or its high end when none were reported;
    an item that paused, failed or was cut off counts what its answered requests used)
    plus that item against the cap (`BudgetCheck.next`); past it the job pauses with `BudgetStop`
    before sending anything. Resume goes on past the cap (the owner saw it and chose to go on).
  - Watch keeps its own per-request check with a key switch (`WatchLedgerJob`), and Dub its start
    card (`DubLengthEstimate`).

## On-device engines

- **sherpa-onnx 2.0.1** (Apache-2.0) on Android arm64, Windows and Linux: speech (SenseVoice, NeMo
  transducer/CTC, omnilingual CTC or Qwen3-ASR per language, + Silero VAD) through its Java API; voice separation and the OCR runtime through its C API with JNA.
- **Voices:** the Nara Mini voices (an encoder and a decoder each) on the same ONNX Runtime (`SharedOrt`), with the
  Burmese frontend in Kotlin; one voice loaded at a time.
- **My voice** (Desktop only): llama.cpp's `llama-tts` (release b13171, one zip per system on `models-1`, unpacked
  into its model folder) runs VoxCPM2 as its own process once per take, like ffmpeg, one take at a time across the
  app; `CloneLevel` levels each take to the reference clip.
- **OCR:** PP-OCRv5 mobile on sherpa-onnx's own ONNX Runtime, then `SubtitleLines` keeps the film's
  subtitle lines.
- **Voice removal:** two separation models, the quieter music per frequency bin, 3 dB lower music
  under speech.
- **Models** are pinned in `config/models.json` with size and SHA-256, mirrored on the `models-1`
  prerelease and downloaded on first use after a card with size and licences. A stopped download
  goes on from its part file; a part the server will not resume (HTTP 416) is dropped, so the next
  try starts again.
- `OnDeviceOffer` reads each model's `gate` (language → `default`, `pass` or `below`) from
  `config/models.json`; no verdict, not offered. The list is split once when the config loads: Android drops models
  over 3 GB peak memory, and a program is kept only for its own system (`OnDeviceOs`). `DeviceFit` checks memory,
  cores and free space before a download.
- An engine runs one call at a time. Closing it (a new model list) never waits: a call that runs keeps
  its models and frees them when it ends; a call after that fails at once.

## Render package

A render package is one project with only what its render needs — `project.json`, `source/`, the
pointed-at artifacts, `render.json` (the export choices the project does not save) and the font —
as a zip that is also a one-project backup. Make it on any Export screen; open it with Projects →
Open package, or render it without a window:

```
AutoFlow --render <package.zip | project folder> [--out <folder>] [--quality preview|export] [--home <folder>] [--source <file | folder>]
```

**Config only** (the card's second button) leaves out the big videos: Movie Recap, Subtitles and
Dubbing the source video, Music Video the shots' videos (a project without any is packed as it is).
`render.json` `leftOut` lists the videos the render needs back with their size and length (Music
Video: the accepted ones); an artifact's `.meta.json` stays. It is not a backup, and the card says
so. Open package reads `render.json` from the zip first and asks for the videos; each is checked by
size and length (±1 s) and copied into the project as an import does, and nothing is unpacked until
all are found. A different file says which size and length it expected. `--source` gives them to
`AutoFlow --render` (Music Video: the folder with the shots' videos); without it, or with another
video, it stops with the same message and exit code 2.

**Open package over project.** `render.json` records `packedFrom` (project id and `updatedAt`). When
the package's project is already listed, Open package asks: Replace or Open as copy. Replace unpacks
next to the project, keeps its `project.json` as `project.json.bak` (until the next save), keeps its
`source/` and artifacts, moves the package's other files in and writes `project.json` last; nothing
is deleted, and a running job of that project refuses it. Only left-out videos the project does not
hold (same path and size) are asked for. A project saved after packing makes Open as copy the main
button. A headless render of a project saved after its `render.json` uses the project's own doc.

**Package for VM** (every Dubbing step, in the step bar) makes a Config only package whose
`render.json` `run` names where a VM run starts (`VmStage.next` in `:core`): `TRANSCRIBE` while there
are no lines, `SPEAK` once the script is approved and a line has no current take, `RENDER` when every
line has one, none while lines wait for translation or approval. The package carries the video's
sound as `sound.flac` (Sound in package, `render.json` `sound`): transcribe needs it, render checks
another copy of the video against it and goes without it when it cannot be written; a project never
keeps or packs its own. A video from Link import keeps its link as `SourceVideo.link`. When the VM renders (next stage speak
or render), the dialog says where it gets the video: that link, a link the owner pastes
(`render.json` `videoLink`), or a file given with `--source`. A `.ts`
rewrapped at import keeps its size as `originalSizeBytes`, so the
owner's own `.ts` is accepted too and rewrapped on the way in.

**VM run** (`VmRunCommand`, `VmRun`) runs a Package for VM's next stage without the window:

```
AutoFlow --run <package.zip> --home <folder> [--out <folder>] [--lang <code>] [--model <id>]
  [--source <file>]
```

It unpacks the package into `--out` with its sound, opens the project with `--home` as the app
folder, and runs the stage with the screens' own job. Transcribe runs the Quick run's on-device
transcribe (its language and model unless `--lang` / `--model`) with the video's record pointed at
`sound.flac` (lead 0; size and length stay, so the work key and Resume match), then points it back.
Speak runs Speak's Start (`DubVoiceModel`, the same DUB_TTS job) for every line without a current
take, only with voices a VM runs (`VmRun.refused`): Edge, an on-device voice in `--home`, My voice
only where its clip is; a Gemini voice stops at a gate. Render (`VmRender`) runs after speak when
the video is at hand, or as the stage: the left-out video from `--source` (by size and length, as
`--render`), else from its link (`render.json` `videoLink`, else `SourceVideo.link`) through Link
import at the phone video's picture height (`VmLinkVideo`, kept in `--home/videos` by link). A copy
that is not the same file passes the copy check (`VmCopyCheck`: the same picture size, length within
±1 s, and `SoundMatch` finds the package's `sound.flac` within one frame of the copy's sound on five
20 s spans) and renders with its own size, length and lead; the return keeps the phone's record.
Then the same export as `--render`; Remove the original voices renders only with voice removal in
`--home` (`AutoFlow --fetch-models remove`), never as Lower, and a take too long for its line stops
it like any gate (`PackageRenderResult.Failed.blocked`); without a video, speak returns its takes (`run.log`
says render skipped) and a render stage stops. The finished video stays in `--out` (`VIDEO <path>`);
the return leaves it out. The Package for VM dialog asks the same
before a package that starts at speak (`RenderPackageModel.vmVoice`): a Gemini voice keeps Make off,
and My voice waits for "The VM has my clip". It writes `<name>-back.zip` (Config only, no
sound, the takes, the phone's `packedFrom`, `run` cleared, this app's version, `run.log` with stage,
model or voices, time and peak memory) and, after transcribe, `<name>.srt` with the original lines. Exit 0 done (`OUTPUT <path>`), 1 failed, 2 bad arguments or a gate (missing models, a sound not
from the video, a video that is not the project's, no video for a render stage). On the phone, Open package refuses a
package whose project format is newer than this app reads before anything is unpacked, and Open
package over project says when another app version made it (`PackageOver.otherApp`). `--run` never downloads:
`AutoFlow --fetch-models transcribe|speak|remove --home <folder> [--lang] [--model]` fetches the
speech model and Silero VAD, an on-device voice and its lexicon, or voice removal, into that home first (the app's own pinned download; exit 0 ready, 1 failed, 2 bad
arguments or not for this computer).

Exit codes: 0 done (the file is printed as `OUTPUT <path>`), 1 the render failed (`FAILED …`), 2 bad
arguments or not a package. It needs only ffmpeg and no key; it uses its own app folder. The Linux
build with its own Java runtime is the `autoflow-linux-x64-<sha>` artifact of the `desktop-smoke`
CI job.

## Storage, sync and security

- App data in `~/.autoflow` (Windows `%USERPROFILE%\.autoflow`); Android projects in the app's
  external files folder, backups in `Download/AutoFlow/`.
- Sync is the user's (Syncthing or a folder copy). Artifacts never conflict; a `project.json`
  conflict keeps both and asks.
- Keys: Windows DPAPI (`~/.autoflow/secrets.bin`), Android Keystore. Never serialized, logged or
  sent anywhere but their service. The diagnostic report masks every saved key and anything shaped like one
  (`key=…`, `x-goog-api-key: …`, `"apiKey": "…"`, `Authorization: Bearer …`), also a key no longer saved. Saving or removing a key holds the app folder's lock, so two keys
  saved at once (also from two open apps) both stay.
- A project folder may come from anyone, so nothing in it decides where a key goes: Watch's
  `upload.json` address is used only when it is the File API's own (https, its host and port, under
  `/upload/`; `FileStore.isUploadUrl`) and its file only when the name is `files/<id>`
  (`isFileName`), else that upload starts again. The AI client (`defaultAiHttpClient`) does not
  follow redirects, since Ktor keeps `x-goog-api-key` on a redirect to another host; only the
  public `models.json` download does.

## Not built on purpose

Backend, accounts, billing, cloud render, automation of Google pages, multiple users, plugins.
