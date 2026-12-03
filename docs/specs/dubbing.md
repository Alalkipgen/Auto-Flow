# Spec: Dubbing (Phase 7, milestone D)

Status: **in progress** — D-0 CI part, D-1a (data + rules) and D-1b (Video / Translate / Dub script screens) D-2 (fit rule, takes, `DUB_TTS` job, Voice step, Shorten) and D-3 (pre-flight, `DubMixer`, Export step) done — owner milestone D on the phone pending; data layout refined by D-88 (video and `st` pointer in `project.subtitles`). Ported from the owner's Phase 7 plan bundle; code facts
re-checked at `8d092a0` (PR #216). Builds on [quick-tools.md](quick-tools.md) (tool projects, `st` document, jobs,
`config/tools.json`). Decisions D-83, D-85, D-86; open questions Q-40…Q-42. **No Dubbing UI before the CI part of D-0 is reported** (phone parts don't block, D-85).

## 1. v1 rules (D-83)
- Short video, **one voice** for the whole video. Speaker voices, lip sync and vocal separation are not in v1.
- **The picture's timing is fixed.** Recap's picture-side fixes (EXTEND, NEXT_RANGE, SLOW_VIDEO, freeze) are never
  used, and Dubbing does not build on `RecapModel` or reuse `RecapFit.rows` (its defaults are 1.5× / 0.7×). Style only
  draws on the picture (subtitles D-106, blur / colour boxes D-107, watermark D-108); it never changes its length or
  speed.
- Subtitle text (`textMy`) and spoken line (`spokenMy`) are different fields. The spoken line defaults to the subtitle
  text, may be shortened, and any change needs the owner's approval before TTS (WorkflowRules gate in `:core`).
- Original sound: **Lower** (constant `clipsVolume`, default `dubbing.originalVolume` = 15 %, Q-40) keeps music and
  effects and the original voices stay quietly audible; **Mute** (`clipsVolume = 0`) removes everything. The UI says
  exactly this. **Remove voices** (Phase 15 F5 U-6c, D-216 / D-217; `DubOriginal.REMOVE`) is offered only where on-device
  voice removal can run: the first segment, and a new Dubbing project's default there. Export runs a `voice-removal`
  task first (reused when made before) and mixes its music & effects at 100 % under the dub, never ducked; where it
  cannot run at Export (no engine, models not downloaded, free memory under 3 GB) the original plays as Lower at
  `dubbing.originalVolume` and the Export step says why. The models card (download with progress, low memory, Ready)
  is under the hint on Voice and in Export's options. The preview plays the original lowered (the voices are removed
  only in the export). Only audio is sent to Gemini, never video — voice removal sends nothing. With **Louder
  between lines** (D-110, Lower only, on Style) the original is at that level only while the Burmese voice speaks and
  back at `dubbing.betweenVolume` (100 %) between lines.

## 2. Steps and screens
Existing `ProjectTopBar` six segments (D-105): **Video → Translate → Dub script → Voice → Style → Export**. A step
opens only when the previous one is done and says why it is locked. A finished step's sticky bar names the next one
(`NEXT_STEP` "Next: {step}"), as in Movie Recap. Videos longer than `dubbing.maxSourceMs` (set after D-0, Q-41)
are refused at Video with `DUB_LIMIT`.
- **Video / Translate:** the Subtitles source chooser and editor (same components, Dubbing top bar). Every line needs
  `textMy` before Dub script opens ("Not translated" count with a jump button).
- **Dub script:** per line: number, times, slot; Subtitle text; Spoken field (defaults to the subtitle text);
  "Use the subtitle text". Sticky: **Approve the dub script** (`DUB_APPROVE`); once approved it is **Next: Voice** and
  "Dub script approved." is said once (the sticky caption, no notice above the lines). Any spoken-line change after
  approval clears the approval (Approve again).
- **Voice:** voice lock, tone, Original sound (Remove voices where offered) / Lower / Mute. Rows: slot, take length, fit chip, ▶, ↻, ⋯ (Edit spoken
  line · Shorten (Gemini)). Chips: Fits · Uses the pause · Faster ×N · +N s too long · No voice yet · Script changed.
  Sticky: Speak n lines (confirm card) → **Next: Style**. Shorten shows old/new side by side; Use → spoken line changes →
  needs approval again → ↻.
- **Style (D-105):** how the dubbed video looks; desktop: options left, preview right. First the **Brand Kit** card
  (D-112): each Library Brand Kit with what it sets here (Caption style · Watermark, or its logo as the watermark) and
  **Apply** — one tap sets the kit's caption style and its watermark image (else its logo, copied into the project) at
  the kit's width, the place kept; a kit's font, colours, layers and intro / outro stay Movie Recap's — then **Save
  this look as a Brand Kit…** (name, Save to Library: the caption style and the watermark with its width, shared with
  Recap). The Captions card — burn
  Burmese subtitles (`textMy`; the `.srt` is always saved) in Movie Recap's caption look (D-106): presets Clean /
  Boxed / Outline, colour (swatches or custom `#RRGGBB`), outline width and colour, box, size Small / Medium / Large /
  XL or custom 0.5–3 ×, Lines on screen 1 / 2 and Line length Short / Long (by default from the frame — D-91), and
  Save style to the Library (shared with Recap). Stored in the project (`DubbingTool.captionStyle`), default white on
  a box at Medium = the old burn. The **Hide things on the video** card (D-107): Bottom strip / Top strip (the video's
  own hard subtitles), the four logo corners and Add a box (as many as needed); each box Blur or Colour (Black / Grey /
  White), moved and resized with buttons or on the preview (touch to pick, drag, pinch / mouse wheel); one blur
  strength Light / Strong; Put my captions on the bottom box (Burmese subtitles centred on the lowest box in the lower
  half). Stored in the project (`DubbingTool.masks`), 0–1 of the video's frame, so the preview and the export match.
  The **Watermark** card (D-108): Set watermark… (png / jpg / webp, copied into the project as
  `library/watermark-<hash>.<ext>`) or a Brand Kit's watermark / logo image (only the image and the kit's width; the
  Brand Kit card applies the whole kit), Change… / Remove, width Small / Medium / Large / custom 5–55 % of the frame, place (four corners,
  centre), Recap's 75 % opacity; over the boxes, under the subtitles (`DubbingTool.watermark`). The **Sound** card
  (D-110): the original sound chosen on Voice (Lower · n % or Mute) with **Louder between lines** (Lower only), then
  Background music as in Movie Recap — Add music… (m4a / mp3 / wav / aac / ogg / opus, copied into the project as
  `library/music-<hash>.<ext>`) or a Library music item, Change… / Remove, Quiet / Medium / Loud (Recap's 10 / 18 /
  30 %) and **Lower the music while the Burmese voice speaks** (on by default: 35 % of its volume under the voice).
  The music loops to the video's length with Recap's 1.5 s fades (`DubbingTool.music`); the preview plays it and the
  ducked original at the same levels as the export. Sticky: **Next: Export** with Previous step.
- **Export:** pre-flight blocks on any "too long", missing or old takes, or no Burmese font when burning. Options:
  the original sound (chosen on Voice; "louder between lines" from Style), Burmese subtitles in the video or only the
  `.srt`, the boxes, the watermark and the background music (chosen on Style, with Go to Style), **Video size**
  (D-111: Original · W×H / 1080p / 720p by the short side, aspect kept; a size that is not smaller than the video is
  greyed out; saved in the project as `DubbingTool.size`), save the voice track as wav. Output mp4 + `.srt`; Done card Open · Share · Save
  to Gallery. Video stream copied when nothing is burned.

## 3. Data
`Project.dubbing: DubbingTool?` (`@EncodeDefault(NEVER)`, D-78): `video: SourceVideo`, `subtitles` (`st` id),
`scriptApproved{hash, at}`, `lock: VoiceLock?`, `tone`, `takes{cueId → au}`, `original{mode: LOWER|MUTE, volume,
duck}` (`duck` D-110), `burnSubtitles`, `captionStyle` (D-106), `masks[{kind, rect, fill}]`, `blurStrength`,
`captionsOnBox` (D-107), `watermark{file, anchor, widthPercent}` (D-108), `music{file, name, volume, duck}` (D-110),
`size` (D-111: the export's short side 1080 / 720, 0 = the video's own size).
None of the Style fields is written while it keeps its default.
`spokenMy` lives on the `st` cues.

## 4. Fit per line (picture fixed)
```
d      = take duration after trimming leading/trailing silence
lineMs = end − start
slotMs = (next.start − minGapMs) − start          // last line: videoEnd − start
if d ≤ lineMs                      → FITS        speed 1.0
else if d ≤ slotMs                 → USES_PAUSE  speed 1.0
else if d / slotMs ≤ maxVoiceSpeed → FASTER      speed = ceil2(d / slotMs)
else                               → TOO_LONG    by (d / maxVoiceSpeed − slotMs)
```
`maxVoiceSpeed` = `dubbing.maxVoiceSpeed` in `config/tools.json`: 1.0 until the owner decides S8 (Q-42), so FASTER
cannot appear before that. A cue never starts before its line, never ends after `next.start − minGapMs`, never cuts
words, and lines that did not change are never re-spoken.

## 5. Jobs and AI
- `AiJobKind.DUB_TTS`, item = cue id, take `au` keyed by hash(`spokenMy` after Lexicon + VoiceLock + tone); resume
  skips current takes; F3 `timings` recorded; processor beside `RecapJobProcessor` (no second job system).
- **Shorten:** `TextProvider.json` input `{lines:[{id, spokenMy, maxChars}]}` with
  `maxChars = floor(chars × slotMs / takeMs × 0.95)`, schema `{lines:[{id, spokenMy}]}`; shown as a diff; the owner
  approves per line. Fake TTS duration = chars × `msPerChar`.

## 6. Mix and export
`DubMixer` (cue builder lifted from `RenderCompiler`: `adelay`, `atempo`, `amix`) builds `VoiceTrack` cues at line
starts with fit speed factors; original at `clipsVolume`. Stem → mux with `-c:v copy`, or into one picture chain
(`DubPicture`: blurred boxes split / crop / `gblur` / overlay and colour boxes `drawbox`, in the list's order, the
watermark — its image the third input, `scale=W:-2,format=yuva420p,colorchannelmixer=aa=0.75`, `overlay` at its anchor —
then the subtitles' `ass` — quick-tools.md §9). If D-0 shows input limits, pre-mix groups of `dubbing.stemGroup` cues into one cue.
Ducking (D-110) follows the dub's own timeline, not a sidechain: each voiced line's span runs from its start to where
its take stops at its fit speed (cut at its slot), spans closer than `dubbing.duckHoldMs` (1 s, or two ramps) are
joined, and the level changes linearly over `dubbing.duckRampMs` (300 ms) just outside each span (`DubDuck`). The
export gives the original `volume='<expression of t>':eval=frame` (its level under the voice, `betweenVolume` between)
and the music — its own input after the watermark, `-stream_loop -1`, `atrim` to the video, the same curve between its
volume and 35 % of it, `afade` in / out — then `amix … normalize=0`. Without ducking or music the command is the one
of before. The preview sets the player's and the music's volume from the same `DubDuck.level`.
A smaller **Video size** (D-111, `DubSize`) adds `scale=W:H` at the very end of the picture chain (after the boxes,
the watermark and the subtitles, which are all placed on the full frame), so their places stay exact; it always makes a
new mp4 (libx264), never a larger picture than the video.

## 7. D-0 gate (owner's phone, before D-1)
2026-11-30 (P11-0 / D-136): S8 listening below is replaced by Voice Bench P11-4 ([§6.6](next-level.md)); speed stays 1.0 until the bench sets the limit. Phone visual / device checks remain optional.

(a) S8 listening at 1.00–1.25× → chosen limit into `config/tools.json`. (b) Three 30–60 s clips through a debug-only
path: per-line TTS time, request count, 429/retries, regenerating one line, naturalness — from `AiJob.timings`.
(c) Renders with 50/150/300 cues on phone and CI. Report in `docs/perf/`; the owner sets the v1 maximum length and
defaults. (c) and the fake-provider counts run on CI before D-1; (a) and (b) on the phone are PHONE_PENDING and
never block (D-85) — Dubbing uses the defaults (1.0×, 10 min) until the owner reports. Edge TTS (D-86) may be used
for dub lines, which avoids Gemini free-tier request limits.

## 8. PRs, tests and acceptance
| PR | Scope | Must include |
| --- | --- | --- |
| D-0 | spikes above | `docs/perf/` report |
| D-1 | `Mode.DUBBING`, Video/Translate reuse, Dub script + approval, flag `dubbing` | `:core` gate tests; editing a spoken line clears approval |
| D-2 | per-line TTS job, fit chips, filters, Shorten with diff + approval | every fit branch and boundary; one-line redo leaves others untouched; kill/resume |
| D-3 | `DubMixer`, Lower/Mute, optional burned `textMy`, pre-flight, mp4 + `.srt` (+ wav stem) | real ffmpeg: every cue within ±40 ms of its line; no overlap; Lower/Mute levels; video copied when not burning |

Owner milestone **D**: three clips plus one at the v1 limit — every line on time, none overlapping, speed never above
the S8 limit, Lower and Mute both correct, one-line redo, resume after kill.

## 9. Proposed UiText (owner checks the Burmese)
Reuse `V3_FITS`, `V3_TOO_LONG`, `V3_NO_VOICE`, `V3_SCRIPT_CHANGED`; Approve stays "အတည်ပြုမယ်" (DESIGN §6).

| Key | English | မြန်မာ |
| --- | --- | --- |
| DUB_STEP_* | Video / Translate / Dub script / Voice / Style / Export | ဗီဒီယို / ဘာသာပြန် / ပြောမည့်စာ / အသံ / ပုံစံ / ထုတ်မယ် |
| DUB_SPOKEN / DUB_USE_SUBTITLE | Spoken line / Use the subtitle text | ပြောမည့်စာ / စာတန်းစာကို ပြန်သုံးမယ် |
| DUB_APPROVE | Approve the dub script | ပြောမည့်စာကို အတည်ပြုမယ် |
| DUB_USES_PAUSE / DUB_FASTER | Uses the pause / Faster ×{x} | အနားယူချိန်ကို သုံးထားတယ် / ×{x} မြန်ထားတယ် |
| DUB_SHORTEN | Shorten (Gemini) | တိုအောင်ပြင်မယ် (Gemini) |
| DUB_ORIGINAL | Original sound | မူရင်းအသံ |
| DUB_LOWER | Lower — music and effects stay, original voices still heard quietly | လျှော့မယ် — တေးဂီတ၊ အသံထူးတွေ ကျန်မယ်၊ မူရင်းစကားသံကို တိုးတိုး ကြားရမယ် |
| DUB_MUTE | Mute — music and effects go too | ပိတ်မယ် — တေးဂီတ၊ အသံထူးတွေပါ ပျောက်မယ် |
| DUB_BURN | Add Burmese subtitles | မြန်မာ စာတန်း ထည့်မယ် |
| DUB_HIDE_CARD | Hide things on the video | ဗီဒီယိုပေါ်က အရာတွေ ဖုံးမယ် |
| DUB_ADD_BOX / DUB_BOX_N / DUB_BOX_BLUR | Add a box / Box {n} / Blur | ဘောင် ထပ်ထည့်မယ် / ဘောင် {n} / မှုန်ဝါး |
| DUB_EXPORT_BOXES | Boxes over the picture: {n} | ပုံပေါ်က ဘောင်: {n} ခု |
| DUB_WATERMARK_FROM_KIT / DUB_KIT_WATERMARK / DUB_KIT_LOGO | From a Brand Kit / {name} · watermark / {name} · logo | Brand Kit ထဲက / {name} · ရေစာ / {name} · logo |
| DUB_EXPORT_WATERMARK | Watermark: {where}, {n}% wide | ရေစာ: {where}၊ အကျယ် {n}% |
| DUB_KIT_APPLY / DUB_KIT_SAVE | Apply / Save this look as a Brand Kit… | သုံးမယ် / ဒီပုံစံကို Brand Kit အဖြစ် သိမ်းမယ်… |
| DUB_KIT_APPLIED | Brand Kit “{name}” applied: {what}. | Brand Kit “{name}” ကို သုံးပြီးပါပြီ: {what}။ |
| DUB_LIMIT | Dubbing works with videos up to {minutes} min for now. | Dubbing က လောလောဆယ် {minutes} မိနစ်အထိ ဗီဒီယိုတွေနဲ့ပဲ ရပါတယ်။ |
| JOB_DUB_TTS | Dub voices | Dubbing အသံ |

## 10. Later / not doing
Later (Labs or v1.1): per-speaker voices (needs speaker labels), vocal separation (Labs spike), voice clone (paid tier). Not doing: lip sync.
