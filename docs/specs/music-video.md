# Music Video

A music video is a song cut into shots. Auto Flow writes a storyboard from the lyrics, compiles one
English video prompt per shot, and hands each shot to Google Flow **by hand**; the user brings the
clips back and Auto Flow assembles them with the song and lyrics. Why it works this way:
[DECISIONS.md](../DECISIONS.md#music-video).

## Steps and gates

Steps: Input → Storyboard → Prompts → References → Flow video → Assembly (Timeline, Style &
Preview, Export). The gates are pure functions in `WorkflowRules`:

| Gate | Needs |
|---|---|
| Generate storyboard | valid settings, lyrics, a duration |
| Compile prompt | the shot's spec and its storyboard approval |
| Make reference | a current prompt and its approval |
| Hand off | a chosen reference and its approval (an uploaded image counts) |
| Accept video | at least one imported video |
| Render | at least one shot with an accepted video; missing shots render as placeholder cards after a confirm |

Approvals are per shot (`storyboard`, `prompt`, `ref`, `video`); Approve all sets every shot whose
artifact exists and is not stale.

**Stale.** An artifact records its inputs; it is stale when a recorded input differs from the
current one: a spec from an older storyboard, a prompt from another spec, global style or character
set, a reference from another prompt, a video from another prompt or reference. User-provided
artifacts record no inputs and are never stale. Stale never blocks viewing or exporting; it blocks
downstream generation and shows an amber badge. Approvals are not cleared; the badge is the signal.

## Input

Lyrics (any language, kept exactly as written; optional `[Verse]` / `[Chorus]` markers), duration
(read from the song when attached), song style, video style, mood, ratio **16:9 / 9:16 / 1:1 / 4:5 /
21:9**, clip length **8 / 10 / 5 s**, storyboard mode **Narrative / Performance / Abstract / Mixed**,
scene language **Burmese / English / Both**, and characters (`{{HERO}}` tokens with an English
description). A song that cannot be attached (not a song file, an empty file, a failed copy) says why
in the app's language.

**Lyric timing.** Line times are tapped (the song plays; the current line big, the next one muted) or
suggested by Gemini. When the timing matches the current lyrics, shots are cut on the synced lines
(a line that starts after the song's end does not move a section); otherwise the timing is labelled
estimated. **Snap cuts to beat** moves cuts to the nearest detected beat (±250 ms, shots ≥ 2 s) from
the app's own beat tracker.

## Storyboard

Two structured-JSON requests:

1. `analyze(lyrics, settings)` → `SongAnalysis`: theme, arc, sections with times and lyrics, motifs,
   palette, characters, and one story-outline line per section.
2. `storyboard(analysis, shots, settings, globalStyle, characters)` → one `ShotSpec` per shot: scene
   text in the scene language, lyrics, and English `subjectEn`, `actionEn`, `settingEn`, `cameraEn`,
   `moodEn`, `lightingEn`, `motifEn`, `transitionEn`, characters.

Invalid JSON is asked again once with the error, then the job fails — a partial storyboard is never
saved. **Write it myself** makes the shots from the song and clip length with no AI, lyrics attached
exactly or marked estimated. Regenerate adds a version; never replaces. When the lyrics change after
the storyboard, a banner offers three choices; new versions carry the unchanged shot specs. "Similar
to #07" is found by word overlap, with no AI.

## Prompts

`PromptCompiler.compile(spec, globalStyle, characters, ratio, durationMs)` → `PromptIR` (subject,
action, setting, camera, lighting, mood, style, expanded characters, negative, ratio, duration). It is
deterministic and never calls a model or translates: model-bound fields end in `En`, human fields in
`My`; an empty `En` field fails with a visible error on the shot card.

Dialects render the IR:
- `VeoFlowDialect`: one or two natural English sentences — subject + action, setting, camera,
  lighting / mood, style — then `Avoid: <negative>`; ≤ 900 characters, no markdown.
- `ImageDialect`: the same without camera motion ("push-in" → "medium close-up"), plus "single
  frame, cinematic still".

Golden tests: `core/src/commonTest/resources/golden/<case>.spec.json` with `.veo.txt` and
`.image.txt`. A dialect change updates the goldens in the same PR (`UPDATE_GOLDEN=1 ./gradlew
:core:desktopTest`, then review the diff).

## References and Flow handoff

Nothing talks to Flow automatically — no page scripting, cookie reuse or private endpoints.

- **Copy Prompt** puts the Veo prompt on the clipboard and sets the shot to Sent to Flow. **Open
  Flow** opens `https://labs.google/fx/tools/flow` in the system browser.
- **Copy Image Prompt** gives the image prompt for Ref A / Ref B; the user makes the image in AI
  Studio or Flow, or uploads one.
- **Export Package** → `packages/shot-03/` (`prompt.txt`, `ref-a.png`, `ref-b.png`, start frame,
  `shot.json` with time, ratio, duration, pass and the suggested Flow mode). **Batch sheet** →
  `packages/batch-<date>.html`, an offline page with every selected shot and copy buttons.
- **Import Video / Image** from a file or the **Inbox** (`<project>/inbox/`, scanned on entry, refresh
  and share; Android copies shared files into app storage first). Videos (mp4, mov) attach to a shot
  — the default is the latest Sent to Flow shot — with a warning when the ratio differs or the length
  is more than 1.5 s off; images attach as Ref A / Ref B. The attached copy becomes an immutable
  artifact and the Inbox file moves to `.cache/inbox-done/`. Long-press or right-click a file to
  delete it after a confirm.
- Shot state: None → Sent to Flow → Imported → Accepted. Sending an accepted shot again keeps the
  accepted video until a new one is accepted. Pass Draft (Veo Fast) / Final (Veo Quality) is a label.
- **Credit log:** after an import the app asks how many Flow credits were used (defaults from
  `config/models.json`), editable; today and this month are shown.

## Assembly

- **Timeline:** not an editor — an ordered clip strip (reorder, trim), the song with offset and
  fades, lyric overlays from the shots, title and end cards.
- **Style & Preview:** lyric style, place and safe area, Brand Kit, watermark, song fades and section
  dissolve, caption languages (a lyric translation is sent only after a confirm card), title / end
  card and karaoke (needs synced timings). The preview is the export's own layout. Lyric lines and the
  cards are measured in pixels (Caption Fit: lines 1 / 2, Short / Long, by default 16:9 one Short line,
  9:16 and 1:1 two Long lines, clear of a bottom watermark); the lyric position (Bottom / Middle / Top)
  is the anchor of Caption Place, with 1 % nudges, Reset and drag on the preview; lines are spaced by
  the font's real line height, so the karaoke's next line never overlaps the sung one. **Word karaoke**
  (synced timings, the sung lyrics only) lights each line's syllables over its time, with or without
  Line karaoke ([subtitles.md, Word karaoke](subtitles.md#word-karaoke)).
- **Export:** the render graph with the song, accepted clips (placeholder cards for missing ones),
  lyrics via libass, Preview / Export, Save, Share and Render package. Cuts and section dissolves sit on whole
  output frames (Frame-exact cuts), so the shots stay on the beat to the end of the song. The Sync check reads
  the finished video back (frames, the song's length and start) and warns, never blocks, when it is out of step;
  Drift probes check the cuts nearest 25 / 50 / 75 / 100 % inside it the same way.
