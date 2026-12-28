# Movie Recap

A recap retells a movie in a short video: the user picks scenes, a Burmese narration is written for
them (by Gemini or by hand), voiced by a voice service or recorded, and the scenes are cut to the
narration with captions, layers and music. Screens: [DESIGN.md](../DESIGN.md#screens). Why it works
this way: [DECISIONS.md](../DECISIONS.md#movie-recap).

## Rights

New Movie Recap asks for the tick "I own this footage or have permission to use it" and keeps it as
`recap.rightsConfirmed`; without it no project is made. Source and Export repeat the one-line notice.
The movie itself is never uploaded unless the user turns on Watch the video.

## Data

`project.recap` (only in Movie Recap projects):

```json
"recap": {
  "rightsConfirmed": true,
  "movie": { "file": "source/movie.mp4", "sizeBytes": 734003200, "durationMs": 6912000,
             "width": 1920, "height": 1080, "hasAudio": true },
  "targetMs": 300000,
  "scenes": [ { "startMs": 0, "endMs": 4200, "picked": false } ], "sceneThreshold": 10,
  "sources": { "subtitles": "source/subtitles.srt", "subtitleTrack": 2, "summary": "source/summary.txt",
               "transcript": "tx_…" },
  "story": "rs_…", "storyApproved": false,
  "voiceLock": { "provider": "gemini", "model": "…", "voice": "Charon", "lang": "my" },
  "takes": [ { "block": "b_1a2b3c4d", "audio": "au_…", "source": "TTS", "durationMs": 3900,
               "spokenHash": "…", "provider": "gemini", "model": "…", "voice": "Charon" } ],
  "chosenTakes": { "b_1a2b3c4d": "au_…" },
  "fit": { "b_1a2b3c4d": "EXTEND" },
  "layers": [],
  "audio": { "movieVolume": 0.2, "bgm": "au_…", "bgmVolume": 0.18, "duck": true, "polish": true,
             "trimSilence": false, "loudnessLufs": -14, "removeVoices": false },
  "captions": { "burn": true, "style": "default", "rect": [0.05, 0.78, 0.9, 0.17], "chunkEdits": {} },
  "looks": ["ZOOM"], "quality": "AUTO", "quick": null
}
```

- The movie is streamed into `source/movie.<ext>` (mp4, mkv, mov, webm, m4v); it is not an artifact
  (too large to hash). A new movie moves the old one to `.cache/replaced/` and clears scenes, story
  and takes. Before the copy, the free space where the project is must hold the movie and 0.5 GB more
  (`MovieDisk`), else the import is refused with both sizes in GB and nothing is copied; a copy that
  stops part-way (a full disk) deletes its temp file. A disk the system reports full reads 0 free,
  not unknown.
- **Story** (`rs` artifact; every change writes a new one and clears `storyApproved`):
  `{ "schemaVersion": 2, "source": "gemini" | "manual" | "quick", "style", "register",
  "blocks": [ { "id", "clips": [ { "inMs", "outMs" } ], "textMy", "speakMy", "film" } ] }`. A block plays its
  clips in order (each ≥ 0.5 s, inside the movie); `speakMy` is the optional speak-as text — captions
  always show `textMy`; `film` (only written when true) marks a film moment. A story is outdated only when
  a clip lies outside the current movie.
- **Takes** are history: a new take is appended and `chosenTakes` points at it. A take is **Stale**
  when `spokenHash` ≠ SHA-256 (12 hex) of the speech text (speak-as or text, after Pronunciation and
  numbers), **Different voice** when its provider, model or voice differs from `voiceLock`.
- Older projects (one script segment per scene) are migrated once on open, after a backup
  `project.v1.bak.json`; nothing is written when the old data cannot be read.

## Source

- **Find scenes:** `ffmpeg -i movie -an -sn -vf scale=320:-2,scdet=threshold=<t> -f null -`, reading
  `lavfi.scd.time` (threshold 10; More scenes 6, Fewer scenes 16). Scenes under 1 s are merged into
  the previous one; scenes over 20 s are split into equal parts. Re-finding keeps picks whose start
  survives.
- **Target length:** 1 · 3 · 5 · 10 min or Custom (whole minutes up to 999). The picked total turns
  amber when more than 20 % off.
- **Subtitles:** text tracks inside the movie are listed with `ffprobe` and extracted offline (subrip,
  ass, ssa, mov_text, webvtt, text); picture tracks say so and offer Transcribe. An `.srt` can be
  imported.
- **Scene transcription:** only the picked scenes without subtitle lines are sent — their audio, cut
  and joined into ≤ 10 min mono 16 kHz AAC chunks — as one resumable job. Lines are saved in a `tx`
  artifact with the ranges already sent, so a scene is never sent twice. The movie's own language is
  kept (never translated).

## Story

- **Find plot** (Plot from Wikipedia) under the summary: the owner searches English Wikipedia by the film's
  title and year (the project's name to start) and picks one of up to five articles (disambiguation pages left
  out); its Plot, Plot summary, Synopsis, Premise or Storyline section, as plain text cut at a sentence near
  3 000 characters, goes into the summary after what is already there, with the line "Source: Wikipedia
  (CC BY-SA 4.0)" and the article's link, and stays editable. Two signed-out GETs to `en.wikipedia.org/w/api.php`
  named by the app's User-Agent, nothing else sent; never automatic, and nothing found, no plot section or no
  connection is a plain notice that blocks nothing. Gate: `tools/wiki-gate/titles.txt`, 20 films, at least 18
  with the right article in the top 5 and 16 with a plot of 500 characters or more, run on Linux with
  `--wiki-gate` ([perf](../perf/wiki-gate-linux-2026-12-13.md)).
- **✨ Write script** sends the summary and, per picked scene, its time, length and subtitle lines
  (≤ 600 characters), and asks for Burmese narration that takes about the scene's length to read (≈ 4
  syllables a second, or the locked voice's **Voice pace** once it is measured). Styles Plain and Commentary; optional script presets (content, tone, hook)
  saved per recap. The answer must name every requested scene once (any order), no unknown or blank
  ones; otherwise it is asked again once with the problem, then fails.
- **Long recaps** go in parts, each told the story so far (the last two texts, names and the
  opening / continuing / last instruction). Part size comes from the measured pace in
  `~/.autoflow/script-pace.json`, so one request takes about 50 s (120–900 s of scenes; 5-minute parts
  before the first measurement). A part cut off at the output limit is halved and asked again. A part
  that gets no answer in 180 s stops the run (the request may already be billed, so it is not asked
  again by itself); the next Write script asks that part in halves, once more for each timeout in a
  row. Finished parts are kept in `.cache/script-draft.json`; the next Write script continues from
  them, and the Story changes only when every scene has its text.
- **✎ Write it myself** makes empty blocks to fill in. Blocks can be split, merged, reordered and
  trimmed, and clips added.
- **Story memory:** cast facts on the project's characters; confirmed facts go into prompts as locked
  context, suggested ones as hints.
- **Approve story** needs a current story with no blank text (a film moment may be blank).
- **🎬 Film moment** (a switch on the block's Script card, with ⓘ): the owner marks a block whose film should
  be heard as it is; the model never marks one. Its text is kept but neither spoken nor captioned (dimmed on
  the card; unmarking brings it back, with its takes). In the render its clips play the film's own track at
  gain 1.0 — also with Remove the movie's voices on — fading in and out over 150 ms at each clip's edges,
  while the narrated clips keep the movie volume (even 0) and the music goes down to the duck level (0.35 of
  its volume) over the film moment, ramping 150 ms outside it. Speak and Speak all skip it, Smart Fit takes
  its clip as it is, lint and Pre-flight's "no voice" leave it out, and matching clips keeps its clips and
  places no other block over its film. The live preview stays narration and music (DECISIONS › Live preview), with a
  "🎬 Film moment" marker while one plays, from the same timeline. A story without film moments renders
  exactly as before. Gate: `FilmMomentFfmpegTest` (the film's sound within 1 dB of the source with the
  movie's voices removed or kept, the music ≥ 6 dB lower over it, the first and last 20 ms following the
  fade, narrated clips unchanged).

## Watch the video

Opt-in for movies without usable subtitles. Flow: proxy → upload → beat ledger (the user approves) →
outline → script → clip matcher → Smart Fit. Nothing after the ledger runs before approval.

- **Proxy:** ≤ 360p, 0.5 fps by default (1 fps offered), low bitrate, mono 16 kHz
  (`config/tools.json` `watch`), cached by source hash.
- **Upload:** Gemini File API, resumable; waits until the file is active; re-uploads after the 48 h
  expiry; deleted after the run.
- **Cost card first:** proxy and upload size, a token range (× 0.8 … × 1.3 of the estimate),
  requests and time; an optional budget per run in Settings → AI stops before a request would pass it.
- **Beat ledger:** windows of ~55 s with 5 s overlap; a beat has an id, absolute start and end
  (1–20 s), type (dialogue, visual, mixed), a Burmese description, the dialogue as heard, cast and
  importance 1–5. Invalid beats are asked again, overlapping duplicates are dropped. The ledger is an
  artifact behind an approval gate; every edit makes a new one that needs approval again.
- **Outline and script:** one outline request over the approved beats, then Write script's parts;
  sentences carry their beat ids.
- **Clip matcher** (code, not the model): each sentence gets one film range inside its beats for the
  clip it needs: its lead, its speech and the pause after it. The speech is measured when the block
  has a current take (the take's voice after its lead); otherwise it is estimated from its syllables
  at the pace of the project's current takes (4 per second without any). An estimated clip is within
  ±15 %; a measured one is never shorter than its take needs and at most 15 % longer. Edges snap to
  the nearest cut within ±0.5 s, and film is never reused unless the block is marked a repeat.
- **Shorts ideas and Save clip:** ideas come from beat times and importance with no request; Save
  clip copies the stretch as it is.

## Voice

- Sources: **Recorded** (Android AAC/M4A, desktop 16-bit mono WAV), **TTS** (Gemini or Edge voices)
  or an **imported** file. Recording needs an approved story. A recording that is empty or could not
  be saved (disk full, no permission) says so and adds no take.
- **Voice lock:** the first TTS take sets the model, voice and language; `speak()` uses exactly the
  lock. A busy model (429 / 5xx after retries) pauses the job ("<model> is busy · Resume"); an
  unknown model fails it. A paused job, also a paused script run (which has no Resume), can be
  cancelled or removed in Jobs. The app never changes model or voice by itself. Change voice… lists the
  takes that would become Different voice and offers to re-speak them or keep them.
- **Speak all** is one resumable job; a block with a current take, or a film moment, counts as done. It goes at the voice
  lock's pace: an Edge lock at `tts.edge.rpm` (20 a minute), a Gemini lock at 3 a minute.
- Polish trims long pauses from an existing take (`POLISHED` take).

## Smart Fit

A block's **budget** is the voice its scene holds: `RecapFit.budgetMs(scene, lead)` = scene − lead −
(`TAIL_MS` − `LEAD_MS`), with the default 200 ms lead scene − 0.4 s. The **block lead** is where the block's
voice starts in its clip, 0–1000 ms per block in ± 50 ms steps on the Fit card (200 ms by default, with Reset;
`recap.blockLeads`, `RecapV2.blockLead`); the budget, the fit, the render's voice cue and its captions and the
preview all follow it. The script prompt's syllables (budget s × the rate), lint's Too long and the Voice fit
chip all count against it.

**Voice pace** is the rate: each voice's measured syllables per second, kept per voice
(`provider/model/voice`) in `voice-pace.json` in the app files (`VoicePace`, `VoicePaceStore`). After Speak all
finishes and after a recap render, the project's current takes (chosen, else newest, never stale; takes of at
least 3 syllables and 1 s) give one sample per voice: the median of syllables ÷ speech without the lead. A sample
with under 30 s of speech, under 60 syllables or a median outside 2–8 syllables a second is skipped, and the same
takes never count twice. The first sample is the pace; each later one moves it by w = speech ÷ 10 min, held to
0.2–0.5. ✨ Write script (Classic and Watch narration parts) asks at the locked voice's pace rounded to 0.1 and
held to 3–5, fixed for the whole run (the system prompt is the same), and saves it as the story's `rate`;
Story's and the pre-flight's Too long check that story at its `rate` (older stories and unmeasured voices keep
`lint.maxSyllablesPerSecond`, 4). The clip matcher estimates blocks at the same rate before the project has
takes. The Fit check shows "Voice pace: Nilar 3.7 syllables/s (measured)" once the locked voice has a sample.
There is no setting; without a sample 4 stays. The cost estimate, the Watch outline and Dubbing do not use it. When the take is
longer than its budget, the block offers in order: **Trim silences** (pauses over 350 ms cut to 200 ms),
**Speed the voice** (up to its voice speed limit), **Slow the picture** (down to 0.8×), **Extend** (the movie
runs on), **Freeze frame** and **✨ Shorten** (an AI rewrite shown old next to new, applied only on approval).
Limits live in `config/tools.json` `smartFit`.

- **Voice speed limits** (`voiceSpeedLimits`, from the Voice Bench): Kore, Puck and Thiha 1.05×, Nilar
  1.15×, Charon 1.00×; any other voice `smartFit.maxVoiceSpeed` (1.00×). Speed the voice shows only for a take
  whose voice may go above 1.00×; a saved speed-up for another voice plays as Extend. The speed-up stays
  `atempo` (instant, offline, no new take).
- **Recommended fit**, for each block past its budget, checked in this order (`smartFit.recommend`): the needed
  speed is within the voice's limit → Speed the voice; the picture needs to slow no further than 0.8× → Slow the
  picture; the voice runs over by at most 1.5 s → Freeze frame; else Extend, with "Too long for every fit:
  shorten the text". A new project uses it for every block without a saved choice (`recap.fitDefaults =
  RECOMMENDED`). An older project never changes by itself: each block shows a **Recommended: …** chip that saves
  that choice, and **Apply recommended** saves the recommendation of every block.
- **✨ Shorten** (`docs/prompts/recap-shorten-v1.md`): a block whose current take is too long for every fit
  (Recommended fit is Extend) shows **✨ Shorten** under the hint; with two or more such blocks, the Fit check
  offers **✨ Shorten all that do not fit (n)**. It asks first (blocks, token range, run budget, Manual AI), then
  sends what each block's voice says (its Speak as, else its text) with at most
  ⌊S × room ÷ take × 0.95⌋ syllables: S = its syllables, take = the current take's spoken length and room =
  `RecapFit.roomMs`, the longest take a fit can still hold there (the budget, sped up to the voice's limit, the
  picture slowed to 0.8×, or the budget plus 1.5 s of freeze) — the ratio rule Dubbing's Shorten uses in
  characters (`ShortenTarget`). The story's register and its confirmed names go with it. An answer over its limit,
  with Latin letters, quote marks, another script or the other register's endings is asked again once with the
  reason, then reported "not shortened". Old and new are shown side by side with their syllables; **Apply** saves
  the new text as the block's text and clears its Speak as (the dialog says so), which clears the story's approval
  and leaves the block's take stale — speaking it again is the owner's choice. Lint's Too long on Story says where
  ✨ Shorten is.

- **Freeze frame** holds the last frame: the block's last clip plays its own range (`Clip.sourceDurationMs`;
  the render reads only that much, `tpad` clones the last frame to the clip's frame count), the movie's sound
  fades out over 80 ms at the range's end and is silent while the picture holds; only the voice and the music
  carry on. The preview's timeline holds the same frame (the one on screen just before the range ends) and
  its clock runs on while the movie waits on that frame.
- **Slow the picture** held at its 0.8× limit says so: "Slowed to 0.8×; *n* s runs on" — the rest runs on as
  Extend.
- The old **Use next range** did the same as Extend and is no longer offered; a saved choice opens as Extend.

## Style

- **Layers** `{ id, type, rect, fromMs, toMs, params }`, rect in 0–1 of the output frame, list order =
  drawing order, captions always last: BLUR (`gblur`, optional feather), IMAGE (logo, watermark; a
  missing image fails the render), TEXT (libass at its list position), BORDER, BACKGROUND (blurred
  copy, image or colour behind the fitted movie when the ratios differ; choosing Image with no picture
  opens the picker and cancelling it keeps the background as it was; an Image background with no picture
  (an older project) shows black bars, in the preview as in the render; the picture is copied to the
  project as `library/<name>` and saved by that path, and an older full path into the project's own
  `library/` is rewritten so when the project opens). Layers are edited on the paused output frame;
  Exact frame renders one real frame.
- **Captions:** each voiced block's text over its take, in chunks of at most the **Recap caption fit**'s
  lines that break at a sentence end, then a clause mark, then a space, then a syllable boundary —
  never inside a syllable. Recap caption fit is the Subtitles chips: Lines (1 / 2) and Length (Short /
  Long), by the frame until chosen (16:9 one Short line, 9:16 and 1:1 two Long lines). Lines are
  measured in pixels (Caption Fit, at the caption's real size, custom factor included): Long = the
  frame's safe width, Short ≈ two thirds, less padding or outline and clear of a bottom watermark. It
  is saved beside the caption style (`recap.captionLines`, `recap.captionLength`, never written while
  automatic), so a caption preset keeps it; preview, chunk editor, burn and `.srt` use it. Dragged chunk
  times are kept in `captions.chunkEdits` while the block has as many chunks as before; another count
  (fit, size or text) goes back to automatic timing. Caption Place (Bottom = on the lowest blur box,
  else the safe bottom; Middle; Top; 1 % nudges; drag) is in the caption style. **Drag caption on preview**
  is a mode of the paused preview, on Style too: a handle sits on the caption (between captions, where the
  first one goes), the big Play and layer picking give way to it, and it ends when its switch leaves the
  screen (every tool). The same cues are burned in and written to
  `exports/<name>.srt`. Caption presets and Looks (Mirror, Zoom 10 %, Fill frame, Warm). **Word karaoke**
  (a project switch on the picture card, off by default) lights each syllable as the block's take says it,
  after its lead and at its voice speed, not with a speak-as text ([subtitles.md, Word
  karaoke](subtitles.md#word-karaoke)).
- **Sound:** movie volume Off / Low 0.2 / Full 1.0, background music (Quiet / Medium / Loud) ducked
  under the voice, voice polish and two-pass loudness to −14 LUFS. **Remove the movie's voices**
  (off by default, where on-device voice removal runs) keeps only the film's music and effects under
  the narration: Export first runs one voice-removal task on the whole movie (reused afterwards);
  where it cannot run, the movie keeps its sound and Export says why.
- **Brand Kits** from the Library apply caption style, logo, watermark, colours, font and layers.

## Export

- **Pre-flight** (from data, no render): blocks with no voice, stale takes, different or unknown
  voice, a take > 2 s over its block with no fix, captions over an image layer, free space < 2 × the
  estimate, the estimated time, the rights notice, and the Burmese quality warnings (lint, numbers,
  AudioCheck, read back — see [burmese-quality.md](burmese-quality.md)). Each row has Fix →.
- **Quality:** Auto = the movie's height up to 1080; 720, 1080, or 1440 when picked. Preview 540p or
  Export, Save to Gallery, Share, Render package.
- **Frame-exact cuts:** every clip covers whole output frames from `round(start × fps)`, so after any number of
  cuts the picture stays within a frame of the voice and captions; Exact Frame shows the same frame as the export.
- **Take onset:** each take's silence before its voice is cut in the export and the preview, so the voice starts
  on its caption 0.2 s into the block; captions and the fit use the spoken length (`BlockTake.speechMs`). A take
  saved without it is measured in memory when its project is shown (off the main thread), so the preview, the fit
  and the captions already cut the lead the first render will; the next save or the first render writes it, and
  showing a project never writes it.
- **Source sound alignment:** the movie's own sound, its music & effects and the scenes' transcription are on the
  picture's timeline, also when the movie's sound starts before or after its first frame. An MPEG-TS/PS movie is
  rewrapped as `source/movie.mkv` right after its copy (docs/ARCHITECTURE.md › Source sound alignment); its text
  tracks are not kept.
- **Sync check:** the finished video is read back (frames, sound length, sound start; ±1–2 frames) and the result
  kept in `exports/<name>.result.json`; a video out of step shows an amber warning and is still saved. Drift
  probes find the frame after the cuts nearest 25 / 50 / 75 / 100 % among the output's frames; a picture more
  than 2 frames from its plan warns too.
- A render needs an approved, current story and at least one current take. Cancel removes only the
  render's own `.part.mp4`.
- **Publish Kit:** Burmese title, description, hashtags and chapters (times from blocks), a thumbnail
  from an Exact frame + a text layer, all saved in `exports/<name>.publish.txt` with Copy per item.

## Quick Recap

A normal Movie Recap project with `recap.quick = { stage, targetMs, style }` (stages Scenes, Pick,
Script, Review, Voice, Render, Done). It needs subtitles or a transcript (otherwise it offers Extract
or Transcribe first). A pick request chooses scenes within ±20 % of the target (else "pick scenes
yourself"); then Write script, a **stop at Story** for Approve / Edit, Speak all with the voice lock
and a 1080p render. Each stage is a Jobs row.
