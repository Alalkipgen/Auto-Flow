# Dubbing

Dubbing replaces a short video's speech with Burmese voices: lines from the video's subtitles or a
transcription, translated, approved, voiced line by line and mixed over the original picture. Why it
works this way: [DECISIONS.md](../DECISIONS.md#dubbing). It reuses the Subtitles source chooser and
editor ([subtitles.md](subtitles.md)) and the voices of [voice-audio.md](voice-audio.md).

## Rules

- **The picture is fixed.** Dubbing never changes the picture's length or speed; only the voice side
  fits. Style only draws on the picture (captions, boxes, watermark).
- **Past 10 minutes asks first** (`dubbing.maxSourceMs`). Picking a longer video for a dub shows the
  length card before any project is made: the whole dub's lines, tokens and USD hint, the time with
  Edge voices and with Gemini voices, the disk it needs against the free space, the run budget's line
  and, on a phone, how often Android's 6 hours a day of background work means opening the app again
  (a job that reaches it pauses and goes on when the app opens). Continue saves the owner's consent for
  that video (`dubbing.lengthOk` = a hash of its file, size and length, so a replaced video asks again);
  Cancel makes nothing. Continue is off when the disk is too small or the run is over the budget's
  limit. A video already in a project without consent is locked at the Video step with See what it needs,
  which opens the same card. `customMaxMs` is a ceiling (0 = none, never below `maxSourceMs`) that is
  refused with the limit; `DubRules.limitMs` is the one limit the script gates, Approve and Speak use.
- **Disk before a dub.** A video whose dub needs more space than is free where the project is (the copy,
  the voice windows, the sound and the output) is refused before the copy, with both sizes in GB. On
  Android, where the length is known only after the copy, the card comes after it and a cancel, the
  ceiling or a full disk delete the copy again. Quick Dub shows the same card; on a phone it adds that
  Quick Dub runs each step by itself, so the phone stays charging and the app is opened now and then.
  Export checks again for the stages still to make (`DubExportDisk`: voice windows not made yet and the
  largest one's stems, the dub sound, picture pieces, the video, voice removal's scratch, 0.5 GB margin)
  and starts nothing when they do not fit, with both sizes in GB.
- **Whole-dub estimate.** `DubLengthEstimate` (pure, linear in the length, from the 10-minute cost
  bench): lines (57–81 per 10 min before Transcribe, the real count after), tokens and a USD hint
  priced per stage (text stages at the bench's rate a token; Gemini voices at their own `prices` rate,
  text in and audio out, shown on the card's Gemini line as the extra they cost), requests, time per stage paced by each provider's requests a minute (Gemini voices 3 a minute;
  Edge 2.4 s a line), disk (the copy, voice windows 0.69 GB/h, the dub sound, voice-removal scratch,
  picture pieces, the output, 0.5 GB margin) against free space, how often a phone run needs the app
  opened (6 hours a day in the background), an Edge suggestion past an hour of Gemini voices, and the
  run budget's verdict. After Transcribe, Approve shows the card again only when the real lines make
  the agreed dub over 25 % dearer (with Gemini voices unless an Edge voice is chosen) and waits for it;
  Continue saves that line count (`dubbing.lengthLines`, cleared by a new consent), so it is not asked
  again until the lines grow past it by the same share.
- **Subtitle text and spoken line are different fields.** `spokenMy` defaults to the subtitle text,
  may be shortened, and any change to it needs approval of the dub script again before speaking (a
  change of a line's times does not).
- Only audio is sent to Gemini, never video. Voice removal runs on the device and sends nothing.

## Steps

**Video → Translate → Dub script → Voice → Style → Export.** A step opens only when the one before it
is done and says why it is locked; a finished step's sticky bar names the next one.

- **Video / Translate:** the Subtitles source chooser and editor in the Dubbing top bar. Every line
  needs Burmese text before Dub script opens ("Not translated" count with a jump button).
- **Dub script:** per line number, times, slot, subtitle text and the spoken field ("Use the subtitle
  text"). **Approve the dub script**; any later change to a spoken line clears the approval.
  - **Dub line timing** (the line's ⋯ button): Start and End (− / + one `subtitles.nudgeMs` step, a
    typed `m:ss.t`, or Use playhead), **Move line** (start and end together, ± that step) and **Shift
    times** (all lines, or from this line to the end; `SubtitleOps.shift`, never before 0:00), with
    Undo / Redo of these edits (each line gets its times back; its text stays as it is now). Each edit
    is a new `st` version at once.
  - The approval covers each line's id and spoken text only (`DubRules.hash`); the times have their own
    `DubRules.timingHash`. A timing edit keeps the approval and the takes (a take's key has no time in
    it), and only each line's slot and fit are checked again.
  - A project approved before this (`DubRules.legacyHash`: ids, times and spoken text) opens approved
    while its lines are as they were; the next save of the lines keeps the approval with the new hash.
  - **Voice offset** (also in the ⋯ menu): where the line's voice starts against its time, −1000 to
    +2000 ms, in ± 50 ms steps or a typed value, with Reset. Stored per line in
    `DubbingTool.voiceOffsets` (not in the `st`), so the approval and the takes stay. One function,
    `DubRules.effectiveStartMs` (through `DubRules.places`), places every voice for the slots and fit
    chips, the export mix and its ducking, the coverage check and the preview.
- **Voice:** voice lock and tone (one voice, or one per speaker), Original sound, and line rows with
  slot, take length, fit chip, ▶, ↻ and ⋯ (Edit spoken line · Shorten). Speak n lines (confirm card)
  → Next: Style. A line that changed after Start (or a script no longer approved) gets no voice; the
  end notice says how many lines were spoken and how many were skipped. Shorten shows old and new side by side; Use changes the spoken line, which needs
  approval again.
- **Style** (desktop: options left, preview right):
  - **Brand Kit** — Apply sets a kit's caption style and watermark (or logo) in one tap; **Save this
    look as a Brand Kit…** keeps the caption style and watermark in the Library.
  - **Captions** — burn the Burmese subtitles (the `.srt` is always saved) in Movie Recap's caption
    look: Clean / Boxed / Outline, colour, outline, box, size Small–XL or custom 0.5–3 × (Medium in 9:16
    = 1/18 of the width), lines on screen 1 / 2 and line length Short / Long (by default from the
    frame: 16:9 one Short line, 9:16 and 1:1 two Long lines; saved as `burnLines` / `burnLength`),
    measured in pixels and kept clear of a bottom watermark (Caption Fit), and Caption Place: Bottom /
    Middle / Top, 1 % nudges, Reset, drag on the preview (in the caption style, so presets and Brand
    Kits carry it; while dragging, the hide boxes on the preview are left alone). **Word karaoke** (a project switch, off by default) lights each syllable as its take
    says it ([subtitles.md, Word karaoke](subtitles.md#word-karaoke)).
  - **Hide things on the video** — bottom or top strip (the video's own subtitles), the four logo
    corners and any number of extra boxes; each Blur or Colour (black, grey, white), moved and
    resized with buttons or on the preview; blur Light / Strong; "Put my captions on the bottom box".
    Boxes are stored in 0–1 of the frame, so preview and export match.
  - **Watermark** — png / jpg / webp or a kit's image, width 5–55 % of the frame, a corner or the
    centre, 75 % opacity; over the boxes, under the subtitles.
  - **Sound** — the original sound with **Louder between lines** (Lower only), and background music
    (own file or Library; Quiet / Medium / Loud) looped to the video with 1.5 s fades and lowered to
    35 % while the voice speaks.
- **Export:** the pre-flight blocks on any "too long", missing or old take, or no Burmese font when
  burning. Options: subtitles burned or only the `.srt`, **Video size** Original / 1080p / 720p (by
  the short side, never larger than the video), save the voice track as wav. Output mp4 + `.srt`;
  Open · Share · Save to Gallery. The video stream is copied when nothing is drawn on it.

## Original sound

| Choice | What it does |
|---|---|
| Remove voices | where on-device voice removal runs (and the default there): Export first runs one voice-removal task (reused afterwards) and mixes its music and effects at 100 % under the dub; where it cannot run, the original plays as Lower and Export says why |
| Lower | the original at 15 % (`dubbing.originalVolume`): music and effects stay, the original voices are heard quietly |
| Mute | nothing of the original |

The preview plays the original lowered; voices are removed only in the export.

The original sound is on the picture's timeline (source sound alignment): a video whose sound starts after its
first frame gets silence first, one whose sound starts before it is cut back to it, in the mix, the voice removal
and the transcription alike (the lead is read when the video is added and saved with it).

## Data

`project.dubbing` (`DubbingTool`): the source video and `st` pointer, `scriptApproved {hash, at}`,
`lock`, `tone`, `takes {cueId → au}`, `original {mode, volume, duck}`, `burnSubtitles`,
`captionStyle`, `masks [{kind, rect, fill}]`, `blurStrength`, `captionsOnBox`,
`watermark {file, anchor, widthPercent}`, `music {file, name, volume, duck}`, `size` (short side; 0 =
the video's own), speakers and the Quick run. Style fields are not written while they keep their
default. `spokenMy` and `speaker` live on the `st` cues.

## Fit per line

```
d      = take length after trimming leading and trailing silence
lineMs = end − start
start  = line start + its voice offset            // DubRules.effectiveStartMs
slotMs = (next start − minGapMs) − start          // next start with its offset; last line: video end − start
d ≤ lineMs                       → Fits          speed 1.0
d ≤ slotMs                       → Uses the pause speed 1.0
d / slotMs ≤ limit               → Faster ×N     speed = ceil2(d / slotMs)
otherwise                        → +N s too long
```

`limit` is the voice speed limit of the line's voice (`DubRules.speedLimit`: its speaker's voice, else the
project voice) from `config/tools.json` `voiceSpeedLimits`: Kore, Puck and Thiha 1.05×, Nilar 1.15×, Charon
1.00×; any other voice `dubbing.maxVoiceSpeed` (1.0). So Faster appears only for those four voices, at most
5 % (15 % for Nilar) faster, played with `atempo`. A line's voice starts at its time plus its voice
offset and never overlaps the previous line's voice (with an offset on this line or the one before, it
waits for that voice's end + `minGapMs`, and never starts before 0:00); it never ends after the next
line's start − `minGapMs` (100 ms) and never cuts words; unchanged lines are never re-spoken.

## Speakers

- **Find speakers** (an AI job over audio chunks with the previous speaker list; "unsure" allowed;
  resumable; cost card) suggests who says each line. Speakers (`S1`, `S2` …) have a Burmese name,
  gender, age group, an optional voice and a confirmed flag. Grouping passed its bench; gender did
  not, so gender is the user's to set.
- Speaker pills on Dub script lines: rename, merge, split, reassign, with the frame at each line's
  start. Voice: a voice per speaker (Gemini or Edge, gender as the default).
- Translation gets the speaker, listener, gender and relation; pronouns follow `config/pronouns.json`
  (see [burmese-quality.md](burmese-quality.md#speakers-and-pronouns)). The **dub auditor** flags
  meaning drift, pronoun mismatches, Latin left in the speech and length, and only suggests.
- **Coverage** (pre-flight): every source speech line has a dub line, no dub overlap over 50 ms,
  original-voice leaks reported when the original is lowered.

## Jobs, mix and export

- **Dub voices** job: one item per cue; a take's key is the hash of the speech text + voice lock +
  tone; Resume skips current takes. Shorten asks for `{id, spokenMy}` within
  `floor(chars × slotMs / takeMs × 0.95)` characters, 30 lines a request, shown as a diff as each
  request is answered, approved per line once the last is in; a failed request keeps the lines before it.
  Its system text is versioned in [prompts/dub-shorten.md](../prompts/dub-shorten.md).
- **DubMixer** places each take at its line start (`adelay`) at its fit speed and mixes with the
  original at its level; stems of 50 cues (`dubbing.stemGroup`) keep the command under Windows'
  length limit.
- **Voice windows.** The voice track is made in windows of about 10 minutes, each cut at the first
  moment after 10 minutes where no line sounds, so no line is split: a window's stems are as long as
  the window and place each take from the window's start, and the window's voice WAV mixes them.
  The export's sound reads the windows in order through the concat demuxer (`voice-<hash>.ffconcat` in
  `exports/dub-parts/`), so no WAV of the whole video is written (a single WAV stops at 4 GiB,
  about 6.2 hours). Disk grows by about 0.7 GB per hour of video, an edited line makes its own
  window again, a window's stems are deleted once its voice is made, and parts no longer in the
  plan are deleted when an export starts (files still being written once it is done). Export works
  this plan out off the main thread. Keep .wav writes the windows into one WAV (RF64 past 4 GiB).
- **Export stages.** The sound is mixed once (`dub-audio`): the original (from the video, or the
  separated music & effects), the voice windows and the music go into one AAC `.m4a`
  (`audio-<hash>.m4a` in `exports/dub-parts/`), exactly the video's length. The video is then made
  with that sound copied in (`-c:a copy`): the picture copied when nothing is drawn, else drawn and
  encoded. A stop during the picture keeps the sound, and another look (subtitles, watermark, size)
  reuses it; the sound file is kept with the voice windows until its plan changes. Once the video has its
  name, the Sync check reads it back against the video's length (frames, the sound's length and start) and
  keeps the result beside it (`<name>.result.json`); a video out of step shows an amber warning on Export.
  While the original is heard (not Mute, not Remove), Drift probes compare 2 s of the dub's sound with the
  source's own at 25 / 50 / 75 / 100 %; a lag over 2 frames warns the same way.
- **Picture pieces.** A drawn picture of 20 minutes or more is made in pieces of 10 minutes
  (`dubbing.pictureSegmentMs`; the last piece up to 20 minutes), cut at 10, 20, 30… minutes of the
  video's own times, so each frame is in exactly one piece (`dub-picture`, `picture-<hash>.mp4` in
  `exports/dub-parts/`, no sound). A piece keeps each frame's time (`-fps_mode passthrough` on a
  1/90000 clock) and draws the subtitles at the video's times; the video then joins the pieces
  through a concat list (`inpoint 0` and each piece's exact length) with the sound, both copied, so
  a variable frame rate and the subtitles across a cut stay where they were. A stop keeps the
  finished pieces and Export again makes only the rest; a piece's name comes from its command and
  the subtitles' text. The pieces are deleted once the video is made, and when that video is
  already there no piece is made again. A shorter or copied picture is made in one go.
- **Ducking** follows the dub's own timeline: each voiced span runs from its line start to where its
  take stops; spans closer than 1 s are joined; the level ramps over 300 ms just outside each span.
  The original gets a time-based `volume` expression and the music the same curve; the preview uses
  the same levels. The expression picks the span by time (a balanced tree of `if(lt(t,…))`), so a
  long dub with thousands of spans costs about as much per audio frame as a short one.
- **Long filter graphs** (over 4 000 characters) go to a file under the project's
  `.cache/ffmpeg-graphs/` and ffmpeg reads them with `-/filter_complex` (an older ffmpeg gets
  `-filter_complex_script`); the file is deleted after the run. One command-line argument may be at
  most 128 KiB on Linux and Android and a whole command 32 767 characters on Windows.
- **Long sources** are tested end to end: a 24-hour plan (voice windows of 600–603.5 s with no line
  cut, 144 picture pieces that add up to the day, voice-removal windows in `Long` frames that share
  their fade, ducking that grows linearly, and no command argument over 4 000 characters or command
  over 32 767), a three-hour export with real ffmpeg on a 160×90 source (18 windows, 18 pieces, the
  sound exact to the sample, a beep and a flash at the end within one frame), and a 10 000-line Dub
  script that saves, loads and lists in the Voice step in seconds.
- **Picture chain** (only when something is drawn): blur boxes, colour boxes, the watermark, then the
  subtitles' `ass`; a smaller Video size scales at the very end so every place stays exact.

## Quick Dub

One confirm card, then Transcribe, Translate, a stop for the review of the lines, Speak and a draft
export. Shown only where the whole run works on this device.

Settings live in `config/tools.json` `dubbing`.
