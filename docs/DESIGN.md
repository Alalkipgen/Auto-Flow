# Design

How Auto Flow looks and behaves. One design system ("Glass UI") and one composable tree serve
Android, Windows and Linux; only the layout changes with the window width. Code: `ui/theme/`
(tokens), `ui/components/` (shared parts), `ui/icons/` (icons), `ui/i18n/` (text).

Mockups: [`mockups/ui-v3/`](mockups/ui-v3/README.md) (screen concepts and contact sheets, built by
`tools/ui-v3-contact-sheets.sh`) and [`mockups/autoflow-ui.html`](mockups/autoflow-ui.html) (the
first desktop concept). Mockups set the structure, not the pixels — the tokens below win.

## Principles

1. **One main action** per screen area (filled primary); others are outline or text. A destructive
   action is never the primary one.
2. **State in words:** tone + icon + word, never colour alone.
3. **Pictures first:** every video item shows a thumbnail.
4. **Group, don't stack:** cards and grouped rows instead of long button columns.
5. **Burmese first:** generous line height; wrap before cutting.
6. **Same parts everywhere:** screens use only shared components and theme tokens, no inline colours
   or sizes.
7. **Honest:** real data only — no fake "Saved", time estimates, quota or sample data. A control
   with no real feature behind it is left out.
8. **Show state, not rules:** explanations sit behind a small ⓘ button, shortcuts behind ⌨. Errors,
   empty states and cost confirmations stay on screen.

## Colours

`AutoFlowColors` (`ui/theme/AutoFlowTheme.kt`). Contrast is WCAG on the stated background.

| Role | Token | Value | Use |
|---|---|---|---|
| Background | `Background` | #0B1020 | screen background (under the glass look) |
| Surface 1 | `Panel` | #131A2E | cards, rows |
| Surface 2 | `Card` | #1A2340 | icon buttons, segmented track |
| Surface 3 | `Surface3` | #222E55 | selected segment, neutral tile |
| Bar | `TitleBar` | #0E1428 | bottom nav, sticky action bar |
| Outline | `Line` / `LineStrong` | #263153 / #3A4878 | borders / outline buttons, filter chips |
| Text | `Text` / `Muted` / `Faint` | #E6EAF5 / #A9B2CB / #717CA2 | body / secondary (8.2:1 on Panel) / group labels, never on cards |
| Primary | `PrimaryFill` / `Purple` / `PrimaryText` | #7C3AED / #8B5CF6 / #A996FF | filled buttons (white text 5.7:1) / selection accent / primary-coloured text and icons |
| Running | `Cyan` | #22D3EE | running jobs, external tools |
| Success · warning · error | `Green` · `Amber` · `Failed` | #22C55E · #F59E0B · #F87171 | containers at 12–13 % alpha |
| Info | `Info` | #2DD4BF | hints such as "uses the pause" |

Icon tiles use a two-stop gradient per tone (purple, teal, amber, blue; neutral = Surface 3).
A selected card has a primary border.

**Glass look.** Tab screens (Home, Projects, Jobs, Library, Settings) have no opaque background: the
shell draws one ambient background behind the scroll (base #090E1D with five soft radial blobs; it
does not scroll), and cards, buttons, chips, tiles and progress bars are translucent fills and
borders over it (`ui/theme/Glass.kt`, `ui/components/GlassControls.kt`). A card with a real
thumbnail is tinted by its picture, otherwise by its type. The phone nav is translucent (base .72 +
a white .08 top line). No backdrop blur and no extra dependency.

## Type

`AfType` (`ui/theme/Type.kt`), sizes in sp.

| Style | Size | Weight | Use |
|---|---|---|---|
| ScreenTitle | 22 | Bold | tab screen titles |
| TopBarTitle | 17 | SemiBold | pushed-screen title (1 line, ellipsis) |
| CardTitle | 16.5–18.5 | SemiBold | hero and card titles |
| RowTitle | 14.5 (13.5 in tiles) | SemiBold | rows, tiles |
| Body | 14.5 | Regular | paragraphs, cue and line text |
| Button | 14 (13 small) | SemiBold | buttons |
| Caption | 12.5 | Regular | meta, subtitles |
| Micro | 11–11.5 | SemiBold | nav labels, chips, step labels, badges |
| Numbers | caption + tabular figures | — | times, counts |

Fonts: Pyidaungsu, then Noto Sans Myanmar (`LocalUiFontFamily`); Latin Inter / Segoe UI; prompt text
monospace. Styles keep the font's own line height (Pyidaungsu 1.72 × size, Noto Sans Myanmar
2.18 ×), never a fixed lower value that would let stacked marks overlap.

**Burmese text rules.** No fixed height on anything holding text (`heightIn(min = …)`). Styles use
`LineHeightStyle(Center, Trim.None)` and, on Android, `includeFontPadding = true`, so stacked marks
(ျ ြ ွ ှ ု ူ ့ ်) are not clipped. Nav, chip, step and button labels may take 2 lines at font ≥ 1.3,
then ellipsis with the full text as the content description. Row and top-bar titles take 1 line
with ellipsis; the detail screen shows the full text. Filters scroll; options wrap. Text is never
cut inside a syllable. The bundled fonts lack ↻, so `AfText` draws that one character itself.

## Spacing, radius and sizes (dp)

`AfSpace`, `AfRadius`, `AfSize`, `AfDesktop` (`ui/theme/Tokens.kt`).

| Token | Value |
|---|---|
| Spacing | 4 · 8 · 12 · 16 · 24; card gap 12 (8 in dense lists); screen padding 14 phone / 24 desktop |
| Card | radius 18 (list and cue cards 14, desktop panes 16), padding 12–16, 1 dp outline, no shadow; attention card + 4 dp left bar |
| Button | 44 visual inside a 48 touch target, radius 12; small 36 / radius 10; desktop sticky-bar buttons ≥ 150 wide |
| Icon button | 40 visual (34 compact) / 48 touch, radius 12 |
| Chip | status 25 high, filter 34 high (48 touch), pill radius |
| Icon tile | 44 (settings rows 32, compact 38, sidebar 26), radius 13 (small 10) |
| Thumbnail | radius 10; list 100×62, compact 64×40, continue 96×60, export 124×74, scene 128×72; player full width 16:9, radius 16 |
| Progress · step bar | 6 high, radius 3 · 4 high segments, gap 6, micro labels below |
| Icons | 22 default · 18 small · 15 extra small · 28 large |

Motion: 150–200 ms fades and expands only; progress animates; the system "remove animations" setting
is respected.

## Icons

Phosphor Icons 2.1 (MIT), copied in as Compose `ImageVector`s — no dependency. Sources and the key
map live in [`tools/icons/`](../tools/icons/MAPPING.md); `phosphor_to_kotlin.py` regenerates
`ui/icons/AfIcons.kt` with only the keys in use. The licence ships as `licenses/PHOSPHOR-ICONS.txt`.

- **Weights:** Regular by default (top bars, rows, buttons, inactive nav); Fill for the active nav
  item, play / pause and status-chip icons; Duotone inside coloured tiles.
- **Colour:** always the tint, never a colour inside the vector.
- **Accessibility:** icon-only buttons have an English and Burmese content description and a tooltip
  on desktop; an icon next to its label has none.

## App icon

The owner's logo: three see-through rounded play shapes (violet, cyan, pink) with a white play, on
dark navy. The master copy is [`docs/brand/`](brand/) (`AutoFlow-Logo.svg` with its background,
`AutoFlow-Mark.svg` transparent, `SHA256SUMS.txt`). Use it as it is: only scaled and padded, never
redrawn, recoloured or cropped.

- **Android:** adaptive icon from PNG layers (`mipmap-*/ic_launcher_*.png`): the logo's background,
  the mark at the logo's own size in the 72 dp visible area (inside the 66 dp safe circle), and the
  three shapes as one colour with the play cut out for themed icons.
- **Computer:** `app-desktop/icons/` holds `AutoFlow.ico` (Windows EXE, installer, Start menu) and
  the 512 px PNG (Linux menu); the window's title bar and taskbar use the 192 px PNG.

The logo layer and Brand Kit hold the user's own logos, not this one.

## Components

All in `ui/components/`; screens use these instead of their own variants.

| Component | What it is |
|---|---|
| `AfButton` | Primary (filled), Secondary (outline), Text, Danger (error outline), Flow (cyan); optional 18 dp icon; `small`; hover +5 %, pressed +8 %, focus ring, disabled 40 % |
| `AfIconButton` | 40 dp square icon button; its label is the description and the tooltip |
| `StatusChip` | the one mapping from state to tone, icon and word (see Status words) |
| `AfChip`, `FilterChipRow` | options (wrap) and scrolling filters with counts; selected = filled primary |
| `Segmented` | single choice on a track, selected segment on Surface 3 |
| `AfCard` | card with optional title, `selected`, `attention` (left bar) and `onClick` |
| `ListRow`, `TableRow`, `SectionHeader`, `EmptyState` | rows: leading tile/thumb · 1-line title + ≤ 2-line subtitle · trailing value/chip/switch; desktop table rows ≥ 48 dp, hover one surface lighter, selected = primary container + 3 dp accent |
| `AfProgress` | determinate only with real progress, otherwise indeterminate — never a guessed % |
| `MediaThumb` | thumbnail with duration badge and play overlay; gradient placeholder with the type icon |
| `AfTopBar`, `StepBar` | pushed-screen bar (back, 1-line title, subtitle with status dot, ≤ 2 actions) and the step segments under it |
| `StickyActionBar` | the screen's main action: phone = one full-width primary or secondary + primary, optional leading control and hint; desktop = hint left, buttons right; follows the keyboard inset |
| `GlassDialog` | every confirm and options dialog (item header, one Danger row, Cancel + action) |
| `GlassList`, `GlassListRow` | one translucent card per section, rows ≥ 52 dp |
| `GlassInfoButton` | the small ⓘ that opens an explanation (⌨ for shortcuts) |
| `ListDetailPane`, `EditorPanes` | wide layouts (below); the bottom nav, rail and sidebar live in `ui/shell/StudioV2Nav.kt` |

**Thumbnails.** `MediaThumbnails` caches 240 px JPEG frames outside the project (rebuildable app
data), extracted off the main thread when a row becomes visible and paused while an export runs.
Frame at 10 % of the duration, clamped 1–60 s. Recap, Dubbing and Subtitles use the source video;
Music Video the first image or the last output; a finished job its output; audio items show a tile.

## Navigation and layout

Destinations: Home · Projects · Library · Jobs, plus Settings (gear). No account or avatar.

| Width | Layout |
|---|---|
| < 600 dp | phone: bottom nav, one column |
| 600–1199 dp | 72 dp rail (icons with tooltips); content max 640 dp centred below 840 |
| ≥ 840 dp | desktop layouts: list–detail panes (Projects, Jobs, Library, Settings), editor panes (Subtitles, Dubbing, project screens) |
| ≥ 1200 dp | 244 dp sidebar (brand, New project, nav, Create shortcuts, Settings at the bottom); the rail while a project editor is open |

The Jobs badge shows the amber Needs-you count first, else the cyan Running + Queued count, hidden
at 0, "9+" above 9. The phone layout follows the width, not the platform. Nothing may clip at font 2.0 in a
1024 × 680 or 1440 × 900 window.

**Back** (top-left and Android Back): dialog or draft → block list → previous step → project list →
Home → "Exit Auto Flow?" (renders keep going in the background).

## Screens

- **Home:** header (Auto Flow, Settings gear) · Quick Recap card (Start Quick Recap…, Step-by-step)
  · Continue editing (the latest unfinished project with thumbnail, step and real progress) ·
  Create: Movie Recap, Music Video, Dubbing · Quick tools: Quick Subtitles and Quick Dub · running
  jobs. A small warning shows only when AI is not ready (tap → Settings). Tools that cannot run on
  this device have no tile. Quick Subtitles and Quick Dub are the Subtitles (blue) and Dubbing
  (amber) tiles, titles only, with one shared Lightning badge (a white disc with `lightning` on the
  tile's top-right corner); Music Video's Draft (Fast) is always a labelled pill or segment, never a
  badge, so the two do not read alike.
- **Projects:** count, New (+), filter chips All + one per mode, rows with thumbnail, title, mode
  chip, a status chip only for a real job state, ⋮ actions; Removed projects; Open package.
  Desktop: a grid of cards (≥ 240 dp) beside a detail pane.
- **Jobs:** Running (thumbnail, step, progress, Pause / Resume / Cancel where supported) · Needs you
  (attention cards: paused = warning with Resume where it can and Cancel, failed = error with the plain
  reason and Retry; long-press removes a finished or paused AI job from history) · Finished
  (play, share, save) · empty state. Desktop: list–detail.
- **Library:** sections Brand Kits · Voices · Pronunciation · Music · Fonts · Presets as glass
  lists, filter chips with counts, one ⓘ next to the title. "Apply" copies an item into the project.
  The Library keeps one centred column on wide screens.
- **Settings:** General (language) · AI & keys (API keys: one Gemini API keys card with up to five
  keys + the Chatbox AI key card; Chatbox models, voices) · Export (defaults) · Storage & checks
  (Backup, Render package, Self-test); footer = version and build. Desktop: categories left, the page right.
- **Movie Recap:** five steps Source · Story · Voice · Style · Export under the step bar, with the
  main action in the sticky bar. Small preview on Story and Voice, big preview on Style; on a phone a
  ▶ in the top bar opens the live preview. Story and Voice list blocks as cards (thumbnail, times,
  status chip, first line, take); Style edits layers on the paused output frame; Export shows the
  pre-flight list with Fix →, quality, Preview / Export, Save, Share and the Publish Kit. See
  [specs/movie-recap.md](specs/movie-recap.md).
- **Music Video:** Input, Storyboard, Shots and the shot sheet (Storyboard · Prompt · Ref A / B ·
  Flow handoff · Videos), Preview, Timeline and Export. Wide: shots list · preview · sheet. See
  [specs/music-video.md](specs/music-video.md).
- **Subtitles editor:** top bar (unsaved dot) · 16:9 player with the current line · cue strip ·
  view Original / Burmese / Both + "To check N" filter · cue cards · edit panel (sheet on phone,
  pane on wide) · Save in the sticky bar. See [specs/subtitles.md](specs/subtitles.md).
- **Dubbing:** six steps Video · Translate · Script · Voice · Style · Export; voice card, line
  cards with fit chips (fits / uses the pause / "+x.x s" with Edit and Shorten). See
  [specs/dubbing.md](specs/dubbing.md).
- **Voice & Audio:** task segmented control, text card, voice card with Change, tone chips, parts
  with play and duration, sticky bar with m4a / wav and "Speak N remaining parts". See
  [specs/voice-audio.md](specs/voice-audio.md).

**Status words** (`StatusChip`): Fits / Done / Accepted = green; length mismatch, Script changed,
Paused, Stale = amber; No voice = neutral; Running = cyan; Failed = red. Model and voice names are
resolved data, never fixed text.

## Interaction rules

- Every destructive or paid action has a confirm card that states what will be made, the real
  request count and what becomes stale.
- Regenerate never replaces: it adds a version; the version chooser shows them side by side.
- Edits are a draft until Save; the draft survives an app kill; leaving with edits asks Save /
  Discard / Keep editing.
- Free path first: a subtitle track inside the video or an `.srt` before Gemini.
- Keyboard (desktop, listed behind ⌨): project screens `Space` play / pause, `←` / `→` previous /
  next block or shot (no wrap); Subtitles editor `Space`, `↑` / `↓`, `Enter`, `Ctrl S`, `Ctrl Z`.
  Text fields, focused buttons, scrubbers and dialogs keep their own keys. No drag-and-drop and no
  drag-to-retime.
- Pointer: hover on every clickable, tooltips on icon-only buttons, visible scrollbars, right-click =
  the same ⋮ menu.

## App language

- English or Burmese, chosen in Settings → General → Language (`en` / `my`), English on first run.
  It is not the OS locale and never changes a project, voice, take, approval or navigation.
- `UiText` (`ui/i18n/UiStrings.kt`) is the stable-key English / Burmese catalogue; a missing
  translation falls back to English and placeholders must match. Messages already on screen use
  deferred `UiNotice` values so they re-translate. Native file-dialog titles read the current
  choice; system pickers and permissions follow the OS.
- Not translated: project names, user text (lyrics, story, captions, speak-as), English prompts,
  pronunciation entries, file names, IDs, model and voice IDs, preset names, units, test tags and raw
  diagnostics (shown with a translated prefix). Product terms such as Auto Flow, Movie Recap, Shot,
  Storyboard and Flow may appear inside either language.
- Every new key has English and Burmese text with the same placeholders and is listed in its PR for
  the owner to check.

## Checks for every UI change

- Font scale 1.0, 1.3 and 2.0 (the owner uses a large font); touch targets ≥ 48 dp.
- The no-clipping test checks every laid-out text: overflow of its own box, clipping by a parent
  (only a scroll viewport or the window edge may hide text), `maxLines` truncation and syllable
  cuts. The Burmese smoke at 360 dp × font 2.0 fails on any overflowing nav, step, chip or button
  label.
- Screenshots: English + Burmese × 360 / 412 / 840 / 1440 dp × font 1.0 / 1.3 / 2.0, desktop windows
  1024 × 680, 1440 × 900 and 1920 × 1080, plus a fallback-font shot (`AUTOFLOW_SCREENSHOTS_DIR`,
  CI artifact `windows-screenshots`). Layout defects are fixed by wrapping, scrolling or minimum
  sizes — never by larger test windows, smaller Burmese type or weaker assertions.
- Language tests: `UiLanguageTest` (catalogue, placeholders, persistence), `UiLanguageVisibleTest`,
  `UiLanguageContentTest` (switching language leaves every project file byte-identical) and
  `CaptionLanguageIndependenceTest` (rendered captions do not depend on the UI language or scale).
