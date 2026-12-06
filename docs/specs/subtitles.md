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
readable video and named `<file name> · <yyyy-MM-dd HH:mm>` (Rename from ⋮). An index entry or job of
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
  used. A likely Zawgyi file is warned about, not converted. A broken file says which cue and saves
  nothing.
- **Transcribe:** audio only, in parts of at most 10 minutes cut at silence (`silencedetect` near each
  10-minute mark within ±30 s, else a hard cut with 2 s overlap), as one resumable job. The confirm
  card shows the sound length, requests, "only the sound is sent", today's usage and the spoken
  language (`transcribe.languages`). Pause / Cancel keep finished parts; Resume sends only the rest.
  Chinese runs on the device (sherpa-onnx); other languages use Gemini.
- **Read burned-in subtitles:** one ffmpeg command samples the bottom 32 % of the frame at 2 fps,
  scaled to 768 px, ten strips to a sheet (5 s of video). A scan with no request keeps only the sheets
  where the text changes; Gemini reads each strip exactly as shown (never translated or corrected),
  answering every strip once. The same line on consecutive strips becomes one cue (edges ± 0.25 s);
  one stray blank or misread strip inside a line is absorbed. Chinese is read on the device
  (PP-OCRv5). See [docs/perf/ocr-subtitles.md](../perf/ocr-subtitles.md).

## Editor

- Lazy list keyed by cue id (smooth with 2,000+ lines). A cue card shows number, times, duration,
  text (two lines) and check chips. Tap = seek and select; ✎ or double tap = edit panel; the list
  follows the playhead unless the user scrolled in the last 3 s.
- View Original / Burmese / Both and a "To check N" chip (tap = next issue). Wide windows: preview,
  cue strip and edit panel on the left, the list on the right; keys Space, ↑ / ↓, Enter, Ctrl S,
  Ctrl Z.
- **Edit panel** (a sheet on the phone): Original and Burmese text, Start / End with ±0.1 s and Use
  playhead, Split here, Merge with next, Add after, Delete (with Undo), Previous / Play line / Next.
  Times accept `h:mm:ss.mmm` or `mm:ss.mmm`; invalid input keeps the old value and says why.
- **Shift times:** all lines or from line n; a shift before 0:00 is refused with the largest allowed
  amount.
- **Checks** never block Save: overlaps next, shorter than 700 ms, line too long (wider than
  `subtitles.maxLineEm` em, measured as captions are), more than 2 lines, empty, not translated, original changed. Overlaps and empty lines
  offer Fix automatically as a draft edit.
- **Draft:** edits go to `.cache/st-draft.json` (debounced 1 s). A newer draft on reopen offers
  Restore / Discard; leaving with edits asks Save / Discard / Keep editing.

## Translate

An explicit action with a confirm card: lines, requests, "only new or changed lines", style
(everyday spoken Burmese by default, Formal offered) and a names list. Batches of 40 lines with 5
lines of context; the answer must return the same ids once, in order, non-empty, else it is asked
again once and then that batch fails alone ("n lines not translated — Retry"). Hand-edited Burmese
is kept unless "Also replace my edits" is ticked. The result is one new `st`; editing pauses while
it runs.

## Export

- **Text:** Burmese by default, Original offered.
- **`.srt`:** instant; Share / Save to Downloads (desktop: the file in `exports/` + Open folder).
- **Video with subtitles:** Dubbing's caption style card — Clean / Boxed / Outline, colour, outline, box,
  size Small–XL or custom 0.5–3 × (a share of the video's short side) — lines on screen 1 / 2 and line
  length Short / Long (measured: Long = the safe width, Short = `subtitles.shortLineShare` of it) — by
  default from the frame (landscape 1 Short line, portrait and square 2 Long) — and Position (Auto /
  Bottom / Middle / Top, ← ↑ ↓ → nudges, Reset, Move on the preview, as Dubbing's). Saved in the project:
  `subtitles.burnStyle` (a project from before it reads `burnLook` / `burnSize` as that style),
  `burnLines`, `burnLength`, `burnPlace`. Both shows each line's original with its Burmese under it in
  one caption (twice the lines). Letters the caption font has
  not are drawn from a font that has them (Settings, built in, then the device's own); on Android, where
  ffmpeg has no font fallback, the burn stops when none has them. A cue
  needing more lines is shown in timed parts inside its own time. The burn keeps the exact size and
  frame rate and copies the sound:
  `-vf "ass=<st>.ass:fontsdir=<fonts>" -c:v libx264 -preset veryfast -crf 20 -c:a copy`. Check one
  frame renders a single frame at a line. The preview shows the burned subtitles before Burn.
- Export blocks only on no lines, an end before its start, or no Burmese font for a Burmese burn.
- **Shorts** (Export → Shorts, also in Dubbing and Movie Recap): the captions keep the source tool's
  caption fit and place, on the band below a landscape picture inside the safe area; Position on the
  Shorts card moves them for the Shorts only (`settings.shortsPlace`; Auto = the source tool's), and
  the Short's file name carries the place.

## Quick Subtitles

One confirm card (language, engine, cost), then Transcribe and Translate run by themselves and the run
stops at the review of the lines; Export opens from there. Shown only where the whole run works on
this device.

Settings live in `config/tools.json` (`transcribe`, `translate`, `subtitles`, `burn`).
