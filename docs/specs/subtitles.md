# Subtitles

The Subtitles tool makes, edits, translates and exports subtitles for one video: from a track inside
the video, an `.srt`, transcription or the subtitles burned into the picture. Dubbing reuses its
source chooser and editor. Why it works this way: [DECISIONS.md](../DECISIONS.md#subtitles).

## Tool projects

Subtitles, Voice & Audio and Dubbing are ordinary project folders with their own mode, listed in
Projects with a mode chip and opened at their last step:

- `project.json` with one optional field per mode (`subtitles`, `voice`, `dubbing`), written only
  when set, so Movie Recap and Music Video projects stay byte-identical;
- `source/` (the copied video or audio), `artifacts/` (`st`, `tx`, `au`), `exports/` (`.part` while
  writing), `.cache/` (chunks, job scratch, the editor draft; never backed up).

Subtitles opens the system picker at once; Cancel creates nothing. The project is made only for a
readable video and named `<file name> · <yyyy-MM-dd HH:mm>` (Rename from ⋮). A video whose copy does
not fit where the project would be (its size and 0.5 GB more, `MovieDisk`) is refused with both sizes
in GB before anything is made; a dub of known length checks its whole run instead (docs/specs/dubbing.md). An index entry or job of
an unknown mode is kept as it is and shows "Needs a newer app".

## Subtitle document (`st`)

```json
{ "schemaVersion": 1, "source": "track:2", "derivedFrom": "st_9c1e0b7a44d2", "lang": "en", "nextId": 1285,
  "cues": [ { "id": "c1", "startMs": 723100, "endMs": 725800, "text": "We have to leave tonight.",
              "textMy": "ဒီည ထွက်သွားရမယ်။", "myFrom": "5be0c2d1", "myEdited": false,
              "spokenMy": null, "speaker": null } ] }
```

- `source`: `track:<stream>`, `srt`, `tx:<id>`, `ocr` or `edit`; `derivedFrom`: the previous version.
- `myFrom` = the first 8 hex of SHA-256 of `text` when `textMy` was made ("Original changed" when it
  no longer matches); `myEdited` = the user typed `textMy`. `spokenMy` and `speaker` are Dubbing's.
- Cue ids never change: a split gives the second half `c<nextId>`, a merge keeps the first id. Save
  writes a new immutable version; only the `project.json` pointer moves.
- Pure operations in `core/subtitles/` with unit tests: split, merge, insert, delete, set times,
  shift, sort, checks, `.srt` in and out, from transcript, apply translation, undo / redo (last 50).
  Times are whole ms, shown to 0.1 s, nudged by 100 ms.

## Source

- **Tracks inside the video:** one card per text track (language · codec · title); picture tracks
  are named and offer Transcribe. Default: a Burmese text track, else the first text track, else
  Import.
- **Import `.srt`:** UTF-8 (± BOM), UTF-16 with BOM, else UTF-8 then Windows-1252, saying which was
  used. A broken file says which cue and saves nothing.
- **Zawgyi:** a likely Zawgyi file or track is warned about and never converted by itself. **Convert to
  Unicode** under the warning saves unsaved edits, converts every line with the Rabbit `zg2uni` rules and
  saves a new version; lines that only Unicode can spell are left as they are.
- **Transcribe:** audio only, in parts of at most 10 minutes cut at silence (`silencedetect` near each
  10-minute mark within ±30 s, else a hard cut with 2 s overlap), as one resumable job. The confirm
  card shows the sound length, requests, "only the sound is sent", today's usage and the spoken
  language (`transcribe.languages`). Pause / Cancel keep finished parts; Resume sends only the rest.
  Chinese (SenseVoice) and Burmese (Nara SAR) run on the device (sherpa-onnx) by default. English
  (Parakeet) is a choice after Gemini; Japanese and Korean offer the device as a choice after Gemini,
  labeled less accurate with its measured error, the allowed error and Gemini's, never picked by
  itself. Cantonese offers Qwen3-ASR 0.6B as a choice after Gemini, Thai offers it labeled less
  accurate, and on Desktop Thai and Hindi also offer Qwen3-ASR 1.7B labeled less accurate (Thai and
  Hindi are told their language before the model hears them); other languages use Gemini. A language
  with more than one on-device speech model (Chinese and Korean also offer Qwen3-ASR 0.6B) shows each as a chip, smallest first — "On this device ·
  Light / Balanced / Best · size" — and the picked one is the one downloaded and heard with. A passed
  choice reads "Bigger / slower"; the on-device card's ⓘ opens each model's Detail sheet (accuracy per
  language against the bar and Gemini, needs, fit on this device, speed, how it was measured).
- **Read burned-in subtitles:** one ffmpeg command samples the bottom 32 % of the frame at 2 fps,
  scaled to 768 px, ten strips to a sheet (5 s of video). A scan with no request keeps only the sheets
  where the text changes; Gemini reads each strip exactly as shown (never translated or corrected),
  answering every strip once. The same line on consecutive strips becomes one cue (edges ± 0.25 s);
  one stray blank or misread strip inside a line is absorbed. Chinese is read on the device
  (PP-OCRv5); with the device chosen, English is also read there, labeled less accurate than AI. See [docs/perf/ocr-subtitles.md](../perf/ocr-subtitles.md).

## Editor

- Lazy list keyed by cue id (smooth with 2,000+ lines). A cue card shows number, times, duration,
  text (two lines) and check chips. Tap = seek and select; ✎ or double tap = edit panel; the list
  follows the playhead unless the user scrolled in the last 3 s.
- View Original / Burmese / Both and a "To check N" chip (tap = next issue). Wide windows: preview,
  cue strip and edit panel on the left, the list on the right; keys Space, ↑ / ↓, Enter, Ctrl S,
  Ctrl Z.
- **Edit panel** (a sheet on the phone): Original and Burmese text, Start / End with ±0.1 s and Use
  playhead, Split here, Merge with next, Add after, Delete (with Undo), Previous / Play line / Next.
  Times accept `h:mm:ss.mmm` or `mm:ss.mmm`; invalid input keeps the old value and says why, and
  Done, Previous, Next, Split, Merge and Add stay on the line with the typed text until it is fixed.
  ± and Use playhead start from the typed time. With "Only lines with warnings" on, ↑ / ↓ move
  through the lines shown; "To check" on a hidden line turns the filter off to show it.
- **Shift times:** all lines or from line n; a shift before 0:00 is refused with the largest allowed
  amount.
- **Checks** never block Save: overlaps next, shorter than 700 ms, line too long (Burmese width as in
  captions), more than 2 lines, empty, not translated, original changed. Overlaps and empty lines
  offer Fix automatically as a draft edit.
- **Draft:** edits go to `.cache/st-draft.json` (debounced 1 s; opening another project or version writes
  a waiting one first). A newer draft on reopen offers Restore / Discard; leaving with edits asks Save /
  Discard / Keep editing.

## Translate

An explicit action with a confirm card: lines, requests, "only new or changed lines", style
(everyday spoken Burmese by default, Formal offered) and a names list. Batches of 40 lines with 5
lines of context; the answer must return the same ids once, in order, non-empty, else it is asked
again once and then that batch fails alone ("n lines not translated — Retry"). Hand-edited Burmese
is kept unless "Also replace my edits" is ticked. The result is one new `st`; editing pauses while
it runs.

## Export

- **Text:** Burmese by default, Original offered.
- **`.srt`:** instant; Share / Save to Downloads (desktop: the file in `exports/` + Open folder). Blank
  lines inside a line's text are left out, since a blank line ends a cue.
- **Video with subtitles:** Dubbing's caption style card (look Clean / Boxed / Outline, colour,
  outline, box, size up to a custom factor), lines on screen 1 / 2 and line length Short / Long — by
  default from the frame (landscape 1 Short line, portrait and square 2 Long lines) — and Caption Place
  (Bottom / Middle / Top, 1 % nudges, Reset, drag on the preview), all saved in the project
  (`subtitles.burnStyle`, `burnLines`, `burnLength`). Lines are measured in pixels (Caption Fit). A
  cue needing more lines is shown in timed parts inside its own time, each at least `subtitles.minCueMs`
  when the cue allows. Both = each line's original and Burmese stacked (two lines per language). The burn keeps the exact size and
  frame rate and copies the sound:
  `-vf "ass=<st>.ass:fontsdir=<fonts>" -c:v libx264 -preset veryfast -crf 20 -c:a copy`. Check one
  frame renders a single frame at a line. The preview shows the burned subtitles before Burn. Word karaoke
  (below) lights each syllable as it is heard. The burned
  video is read back by the Sync check (frames, the sound's length and start) and warns when it is out of step.
- Export blocks only on no lines, an end before its start, or no Burmese font for a Burmese burn. Latin
  and digits in Noto Sans Myanmar are drawn in Pyidaungsu; a character neither has (♪, Chinese,
  Japanese, emoji) is drawn from the first font that has it as outlines — Settings, built in, then the
  phone's own on Android — copied into the project's fonts and named in the `.ass`; one no font has is
  left to the system and never blocks the burn. libass draws no colour emoji (the phone's emoji font is
  bitmaps), so emoji need an outline emoji font such as Noto Emoji in Settings.

## Word karaoke

A project switch, **Word karaoke** (`settings.wordKaraoke`, off by default, so older renders stay as they
were): each syllable of a burned caption lights up when it is heard. Lit text is the caption colour; text
not heard yet is the caption colour at Line karaoke's dim (`#8C` alpha, `WordKaraoke.dim`).

- **Steps, not a sweep.** One step per Word timing unit (`WordTiming.units`), so a step never falls inside
  a Burmese syllable (stacked consonants, kinzi and medials stay with their syllable); spaces and marks
  light with the unit before them. The `.ass` writes `{\kN}` (centiseconds) before each unit, with the
  highlight as PrimaryColour and the dim as SecondaryColour, in front of a fallback font's switch
  (`AssWriter`); a sweep (`\kf`) would colour `ေ` and `ြ` (drawn left of their consonant) at the wrong time.
  A fully lit line has the plain line's glyphs (`RealSubtitleBurnTest`).
- **Times:** Word timing in output time (`WordKaraoke.steps`): a unit lights at the first syllable time that
  reaches it, never before the unit before it, and inside its timed part (a cue shown in parts: never before
  the part shows, at the latest when it ends). Steps are whole centiseconds, as the `.ass` holds them. A cue with no times, or
  whose parts do not hold its text's units in order, is shown plain.
- **Preview = export:** the preview and Exact Frame draw the same steps (`Overlay.karaoke`, an
  `AnnotatedString` with the dim from the first step not reached yet).
- **Where** (the switch sits with each tool's caption style): Subtitles Export (Original, or Burmese when the
  source is Burmese; the transcribed line's tokens while it is as it was heard, else its syllables over the
  cue), Dubbing Style (the take's Word timing while it says the line's text, else its syllables over the
  voice), Movie Recap's picture card (each block's take, after its lead and at its voice speed; not with a
  speak-as text) and Music Video's karaoke card (synced timings and the sung lyrics only, each line's
  syllables over its time; with Line karaoke the next line still waits dimmed). Hidden for translated
  subtitles, whose text is not what is heard. A Subtitles or Dubbing burn's files get `-karaoke` in their
  name while it is on.

## Quick Subtitles

One confirm card (language, engine, cost), then Transcribe and Translate run by themselves and the run
stops at the review of the lines; Export opens from there. Shown only where the whole run works on
this device.

Settings live in `config/tools.json` (`transcribe`, `translate`, `subtitles`, `burn`).
