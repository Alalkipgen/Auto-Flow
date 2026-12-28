# Config only VM work

Planned, nothing built yet; the order and progress are in [PLAN.md](../PLAN.md), the owner's choices
in [DECISIONS.md](../DECISIONS.md#jobs-and-rendering). Facts below were checked against v1.2.0.

## In short

- The phone stays where the owner works and decides. A Linux VM runs only heavy, unattended stages the
  app already has: transcribe, speak and render.
- Transport: the phone packs a Config only package with one aligned sound file. The VM runs the next
  stages headless and writes a Config only return package. The phone opens it over the same project.
- Default flow is Two-trip dub: VM transcribes → phone translates, reviews and approves → VM speaks and
  renders. The VM renders whenever it can download the video; otherwise the phone renders.
- Translate stays on the phone (or Windows): the text service, Manual AI, or Translate with a chat app.
- One-trip dub on a Linux VM needs a translator that runs without keys. Only On-device translate
  (Hy-MT3) can do that. It is decided after the build-now features are in real use.

## What the code does today

1. Linux has no cloud AI. Desktop secrets exist only on Windows (`DpapiSecureStorage`, DPAPI); every
   other OS is Unsupported, with no environment fallback (AGENTS.md). A Linux VM cannot use Gemini:
   no cloud transcribe, translate, Gemini voices, Shorten or audit.
2. On-device transcribe runs on Linux (sherpa-onnx, Nara SAR Burmese by default).
3. VM voices: Edge voices (internet, no key) and On-device voices. My voice (VoxCPM2) runs on Desktop;
   Android gets it only as a guarded opt-in (short settings, 8 GB phones with dot-product instructions,
   about 76 min per 10 min of speech). Its clip is kept only on the device where the owner made it
   (`MyVoice`).
4. Linux ships only as `autoflow_<version>_amd64.deb`, and `llama-tts` is pinned for linux-x64 and
   windows-x64 only. The VM must be x64.
5. Headless mode only renders: `--render` runs `PackageRenderer.render`. No job runner for transcribe,
   translate or speak, no model download; `--home` defaults to a folder in `--out`. Now `--run`
   transcribes and speaks too.
6. Packages carry no sound and no voice-removal output: `RenderPackage` skips `exports/`, `inbox/`,
   `packages/`, every `.cache/` and the left-out videos.
7. Opening a package never replaced a project: `ProjectZip` lands it as `Name (restored)` with the same
   project id, and `ConfigOnly.copyIn` copies the video into each copy. Now Open package over project
   asks Replace or Open as copy.
8. `PackageRenderer.doc()` prefers the doc in `render.json`, so a project changed after packing could
   render its old doc. Fixed: `render.json` records `packedFrom`, and a project saved after it renders
   its own doc.
9. Only Dubbing has hard step locks. Script, Voice, Style and Export close on unsaved changes and on
   `DubRules`; `TOO_LONG` and the unsaved lock are never bypassed. Voice stays closed until the script
   is approved, so a voice chosen ahead must come from the package dialog.
10. Translate options are per run: names are an in-memory map (`SubtitleTranslateModel`), style comes
    from the confirm card.
11. `ConfigOnly.match` wants the exact size and the length ±1 s. A `.ts` source is rewrapped to MKV at
    import, so a package records the MKV's size, not the file the owner has. Fixed: `SourceVideo`
    keeps `originalSizeBytes`, and Open package accepts that file too and rewraps it on the way in.
12. Every reader of a video's sound puts `SourceSound.input(leadMs)` before `-i` and `ALIGN` on the
    sound. `input` only shifts an early sound; a late sound relies on the picture to hold zero. A file
    with only sound starts at its first sound, so a late sound loses its lead there (the same reason
    `.ts` is rewrapped). `PauseFinder` reads `video.file` with no lead at all. Fixed: it reads with the
    video's lead.
13. `VideoTranscriber` keys its work on `sizeBytes-durationMs` and reads 16 kHz mono through `SpanPcm`;
    Find speakers reads the same way.
14. Today's `.srt` import is a source import, not a translation import.
15. Speed and memory in `config/models.json` come from Linux runners (Nara SAR on a 2 vCPU, 4 GB VM;
    Qwen3-ASR and VoxCPM2 on a 4-core runner). Phone figures are still pending.
16. A project does not keep the link its video came from: `SourceVideo` has file, size, length, picture
    and sound lead; the left-out record has path, size and length.
17. Link import works on a Linux server (link gate 31/31, signed out, data-centre address): lookup,
    ranged download, stream-copy merge with ffmpeg, probe. The phone runs its own ffmpeg 9.0.2; a PC or
    VM runs the owner's install; a site may offer another format. A copy fetched on the VM can differ in
    bytes, and `ConfigOnly.match` (exact size) refuses it.
18. A Dub render on the VM runs the same `DubExportModel` as the phone: it mixes the original sound with
    the project's `audioLeadMs`, and "Remove the original voices" runs voice removal first or falls back
    to Lower with the reason shown on the step.

## Flows

### Two-trip dub (default)

1. Phone, any step: Package for VM (next stage: transcribe). Carries the project, `render.json` and the
   aligned sound, plus the video's link when it has one.
2. VM: `AutoFlow --run <package> --home <dir>` transcribes on device and writes the return package,
   plus the original lines as `.srt` beside it.
3. Phone: Open package over project. Translate (text service, Manual AI or chat app), Dub script,
   Approve, then the voice and Style.
4. Phone: Package for VM (next stages: speak and render). Gemini voices speak on the phone first (keys
   stay there), so the package is render only.
5. VM: downloads the video (see VM render), speaks, renders. The finished video stays in `--out`; the
   return package carries the project and takes. A gate (missing or `TOO_LONG` take, copy check, voice
   removal not ready) stops before render with exit 2, and the return goes to the phone for fixing.
6. The VM cannot get the video: it speaks only for a heavy voice, and the phone renders.

### One-trip dub (opt-in, only after On-device translate passes)

- Package dialog: one project voice that runs on the VM, style, names, and "Approve without review"
  (off by default, chosen per package). Stored in `render.json` with fields old apps ignore.
- VM: transcribe → translate on device → the long-video consent check (`lengthLines`, 25 % more lines
  → stop) → approve, marked automatic → speak → render when it can get the video.
- Anything missing (no translate model, voice not on the VM, a rule stops it): the VM stops after the
  last finished stage and the return is a normal Two-trip return.
- Phone: "Approved without review" shows until the owner approves; a line edit clears the approval as
  today; only changed lines are spoken again.
- One voice only; a cast from Find speakers stays Two-trip.

## Features, in order

Each is done fully or dropped. Bars are fixed here, before anything is measured.

### Build now

1. **Phone baseline check** (no code)
   - One 10-min clip on the owner's phone: time and peak memory of transcribe, translate, speak and
     render, per engine used, next to the runner figures in `config/models.json`.
   - The existing path once: phone Render package → `AutoFlow --render --source` on the VM.
   - Done: the table is in PLAN.md; the VM render works or its failure is filed.
   - Why first: only stages that are slow on the phone are worth a trip.
2. **Open package over project**
   - A package whose project id exists asks: replace the project (keep `project.json.bak` and
     `source/`, add new artifacts) or open as a copy (today's `(restored)`).
   - The package records `packedFrom` (project id and `updatedAt`). If the phone project changed since,
     the dialog says so and "Open as copy" is the default.
   - No second video copy when the project already has a matching video.
   - `doc()` fix: every pack writes a fresh `render.json`; a project newer than its `render.json`
     renders its own doc.
   - Done: tests for replace, `.bak`, conflict and the doc fix; one package opened twice leaves one
     project and one video.
3. **Package from any step**
   - "Package for VM" on every tool step, not only in Export after Approve, with the size and the next
     stage (`run` in `render.json`: transcribe, speak or render).
   - `.ts` sources: the left-out record also keeps the original file's size and length, so the owner's
     file is accepted on the VM.
   - Done: packages made at Video, Translate, Dub script and Export open on the VM with the right next
     stage; the `.ts` case passes the link check.
4. **Sound in package**
   - At pack time the phone writes one sound file for the left-out video: its first sound track, read
     with `SourceSound.input(audioLeadMs)` and `ALIGN` as transcribe reads it, written as 16 kHz mono
     FLAC. Its zero is the video's zero, so the VM reads it with lead 0.
   - Why this form: a stream copy loses a late sound's lead, and fixing that means teaching every
     reader about sound-only files. 16 kHz mono is what on-device transcribe and Find speakers read;
     FLAC is lossless and built into the phone's ffmpeg.
   - Tested on clips with a late (+279 ms) and an early (−381 ms) sound: speech starts at the same ms
     as from the video; a span read from the start differs by at most 5 of 32767; later spans sit
     0.19 ms apart; pauses land on the video's timeline.
   - The record keeps the video's `videoKey` and length, so transcribe's work key and Resume match.
   - Only in the package, never in the project; return packages leave it out. Every Package for VM
     carries it: transcribe needs it, and render checks another copy of the video against it (without
     it, the VM renders only the same file).
   - `PauseFinder` gets the video's lead, so the phone (reading the video) and the VM (reading the
     sound file) find the same pauses.
   - Done: late-lead, early-lead, TS and VFR fixtures give the same speech start within 1 ms and the
     same pauses within 1 frame from the sound file as from the video (an MPEG-TS with late sound is
     rewrapped first, as the app does); the sound file's size for the
     owner's 10-min clip is in PLAN.md.
5. **VM run**
   - `AutoFlow --run <package> --home <dir> [--out <dir>]` runs the package's next stages with the same
     `:core` jobs and rules as the phone, then writes `<name>-back.zip` (Config only) and, after
     transcribe, the original lines as `.srt`. Exit 0 done, 1 failed, 2 stopped at a gate (says which).
   - `AutoFlow --fetch-models <task> --home <dir>` fetches on-device models from `config/models.json`
     (pinned SHA-256, models-1 mirror) into a home that stays. `--run` never downloads.
   - The package dialog only gives the VM a voice it can run (Edge, On-device; My voice only when the
     owner says the VM has his clip).
   - The return records the app version; the phone warns on a different version and refuses a newer
     project format. A short `run.log` (stage, model, time, peak memory) rides along.
   - Done: on the owner's clip, VM transcribe from the sound file matches phone on-device transcribe
     from the video with the same model (same line count, cue times within 1 frame, the same text in at
     least 98 % of lines); the phone accepts VM takes without speaking again; the return opens over the
     project.
6. **VM render**
   - Link import keeps the link in the project (`SourceVideo.link`, written only when set). The package
     dialog shows where the VM gets the video: that link, a link the owner pastes (old projects, his
     own cloud copy), or a file he puts on the VM (`--source`).
   - `--run` gets the video before render: `--source` as today, else the link through the app's own
     Link import into `--home` (kept by link for later runs), picking the phone video's picture height.
   - The same file (size and length) renders as today. Another copy is accepted only with the same
     picture size, the length within ±1 s, and the package's aligned sound lining up with the copy's
     sound within 1 frame on spans across the film. The VM then uses the copy's own size, length and
     lead for this render; the return keeps the phone's video record. Otherwise exit 2 with the reason.
   - "Remove the original voices": the VM runs voice removal itself (separation model from
     `--fetch-models`). When it cannot, `--run` stops with exit 2 instead of falling back to Lower.
   - The finished video stays in `--out`; the return package leaves it out, like `exports/`.
   - Done: the owner's file by `--source` and by a pasted link renders; a YouTube link fetched on the VM
     passes the copy check and matches a phone render of the same project (voices and captions within
     1 frame); another video of the same length and a copy shifted 0.5 s are refused; a `TOO_LONG`
     take and a missing separation model stop before render.
7. **Translate with a chat app** (needs no VM; can go alongside the others)

### Decide later

8. **On-device translate gate**: only if the owner still wants One-trip dub on a Linux VM after using
   Two-trip dub on real work.
9. **One-trip dub**: only if the gate passes.

## Translate with a chat app

After transcribe, export the lines as `.srt`, translate them in the Gemini, ChatGPT or Claude app (free,
no key), import the result and go on to Dub script.

Where it breaks today
- "Import subtitles" is a source import: it saves a new first version (`SubtitleOps.fromCues`) with new
  ids, the file's text as the original, no Burmese, speakers and spoken lines gone. A translated file
  imported this way puts Burmese in the original, leaves every line "not translated" so Dub script
  stays closed, and drops the approval and takes.
- Nothing compares the file with what was exported: count and times are not checked, cue numbers are
  ignored and cues are sorted again.

What to build (`:core`, pure)
- Export: the lines Translate would send (text, no current Burmese, typed lines only with "Also replace
  my edits"), in time order, from the saved version. The version id goes into project state, which
  travels in packages (`.cache` does not).
- Import, from a file or a paste: drop a code fence and talk around the cues; Myanmar digits in number
  and time lines count as digits. The file is refused, saving nothing, when the cue count or any time
  differs from the export; the notice names the first cue and what is wrong.
- Per-line checks as the text service has them (not empty, sane length, no letters of another script),
  plus Zawgyi, which is refused here. Good lines are filled after a confirm that lists the rest;
  "Export the lines left" makes a small file for another try.
- Apply with `SubtitleTranslate.apply`: Burmese goes into `textMy` with the `myFrom` stamp; a line whose
  original changed since the export is skipped. Ids, times, speakers and spoken lines stay; the
  approval is asked again as after any Translate.
- "Copy instructions" beside the export, from the same rule pack: style, names, story memory, who speaks
  to whom, and the length rule (a dub line's room runs to the next line's start, not to the cue's end).

Where it sits
- Translate step, both tools: a third way beside the text service and Manual AI, "Chat app (.srt)":
  export and instructions → "Waiting for the translated file" → Import (file or paste) or Cancel.
  It is offered even without a text service (Start stays off). The export goes to `exports/` as
  `<project>-orig-<version>-chat.srt`; the wait is `subtitles.chat` (version, "Also replace my
  edits", time range, the card's style and names), cleared by Fill or Cancel. Back on the Fill
  confirm keeps the wait. A long film goes out 100 lines at a time (`ChatTranslate.PART_LINES`); after
  Fill, "Export the lines left" sends the bad lines and the next part the same way. "Copy
  instructions and lines" puts the `.srt` text after the rules for chat apps that take no files.
- VM: the VM writes the original `.srt` beside the return package; import, review and approval happen
  on the phone. The VM never imports a translation and goes straight to voices.

Traps
- Chat apps merge, split or renumber cues, turn `-->` into `→`, drop the hours, add a preface or stop
  halfway through long Burmese output. Each is refused with the cue named; a long film exports in parts
  by time.
- Some phone chat apps refuse `.srt` files: share as plain text and accept a pasted answer.
- No brief means long lines and mixed pronouns; Dub script review catches them before any voice.

Done when
- The exported file imported unchanged is refused (not Burmese) and nothing changes.
- Every refusal above has a test and leaves `project.json` and the artifacts unchanged.
- One owner clip translated in the Gemini, ChatGPT and Claude apps imports with every line filled and
  ids, times and speakers unchanged, or is refused with the right cue named.

## On-device translate (Hy-MT3)

Only for One-trip dub on a Linux VM, as a gated Desktop and VM choice, never a default and not on the
phone first. Two-trip dub with Manual AI or a chat app needs no translator on the VM.

For it
- The only way a Linux VM can translate without a person.
- Apache-2.0 with no extra terms; Burmese (`my`) is supported; official GGUF for llama.cpp.
- Its prompt forms match the Dub brief: names, style, context, length and one line out per line in.

Against
- Size: 1.8B Q8_0 1.91 GB, 7B Q4_K_M 5.15 GB, 30B-A3B Q4_K_M 19.5 GB; all far above the 500 MB limit
  for a default.
- No published Burmese score. The paper's all-pairs average is 82.1 for 1.8B Q8, about 90.5 for 7B and
  92.3 for 30B-A3B; the 1.8B loses up to 2.5 points at Q4 on low-resource pairs, so 1.8B only as Q8_0.
- A new llama.cpp program: only `llama-tts` (b13171) is pinned. Translation runs through `llama-server`
  (one process per job, so the model loads once) or `llama-completion`; check that b13171 runs Hy-MT3,
  or pin a newer release.
- Speed and memory on the VM's CPU are unknown.

If the owner says yes
- DECISIONS: amend the Engines line from voice cloning only to voice cloning and translation, run as its
  own program for one Translate job, a pinned release, one zip per system on models-1.
- GLOSSARY first: "On-device translate".
- `:ai`: an on-device text engine for Translate only (not Shorten, audit, cast, Find speakers or Recap
  writing). Prompts from `TranslateBrief` in the prompt files; model names only in `config/models.json`.
- Candidates by VM memory: 1.8B Q8_0 (4 GB or more) and 7B Q4_K_M (8 GB or more).

Gate (the owner's Burmese dub material: three clips, at least 300 lines, Gemini as the reference)
- Line alignment 100 % after one automatic retry of a failed chunk.
- Burmese Unicode only: no Zawgyi, no other script except names the owner keeps.
- The names list followed in at least 95 % of uses.
- Lines that fit their slot: at most 10 points below Gemini.
- Owner's blind A/B, usable without edits: at least 80 % of Gemini's rate → ✅; 60 to 80 % → ⚠ "draft,
  review the lines"; below 60 % → delete.
- VM CPU: a 10-min clip's lines in 20 min or less; peak memory recorded.
- One fix round, prompt only. Still failing: delete the engine, drop One-trip dub on Linux and say why
  in DECISIONS.

## Not doing

- Config Mode "No Block": `TOO_LONG` and the unsaved lock are never bypassed; One-trip choices live in
  the package dialog.
- Keys on Linux, from the environment or a file: against the hard rule.
- A bridge that writes `project.json` from outside the app: the VM runs the same app instead.
- GUI or builds on the VM: release artifacts only, the same version as the phone.
- A stream-copied package sound with lead fixes in every reader: the aligned sound file replaces it.
- Opus audio for the package sound: no libopus in the phone's ffmpeg.
- Quicks in VM packages.
- Voice removal output in packages: it lives in `exports/`; a VM render makes its own.
- VM-side import of a translated `.srt`: nobody reviews the lines before the voice.
- My voice clip inside packages.
