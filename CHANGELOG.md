# Changelog

## v1.0.2

- **Caption width**: every tool's captions (Movie Recap and Quick Recap, Dubbing and Quick Dub, Subtitles and Quick Subtitles, Music Video lyrics and cards, Shorts, the Recap chunk editor) break their lines by measured width, not by letter count: Long fills the safe width, Short about two thirds (`subtitles.shortLineShare`), after the box padding or outline and clear of a logo beside the captions. The 540p preview and a 720p or 1080p export break the same lines, on the phone, the computer and `--render`. A large or custom size (up to 3×) now shortens the lines instead of running off the frame, and 9:16 Short and Long differ again. **Looks different:** more Burmese fits a line than before.
- **Caption defaults by the frame**: with nothing chosen, 9:16 and 1:1 show two Long lines, 16:9 one Short line (Movie Recap, Dubbing, Subtitles, Music Video, Shorts). A 16:9 recap that never chose its lines now shows one line, not two. When a recap's number of chunks changes, its dragged chunk times go back to automatic.
- **9:16 captions above the apps' buttons**: the bottom caption of a 9:16 video sits above the safe area's bottom 20 %, where the lyrics already were, not at 8 % under TikTok and Reels buttons. **Looks different.**
- **9:16 subtitle size**: Dubbing, Subtitles and Shorts size their text by the video's short side, so 9:16 Medium is 60 px at 1080 (as Movie Recap), not 106 px. 16:9 and 1:1 are unchanged. **Looks different.**
- **Line breaks**: a line no longer breaks inside a syllable with a dot below or anusvara before its asat (ကြည့်, သည့်, ပြည့်, ကန့်, မြင့်), after a number (`3 ခု`, `၁၂ နာရီ`), or between digits; the last two lines of a sentence are balanced; a chunk is shown at least 0.7 s when its cue has room. Subtitles' Both shows each line's original with its Burmese under it in one caption (twice the lines), not two captions over each other.
- **Caption place**: a whole caption stays inside the frame (a caption on a blur box at the side or the bottom edge was cut); a caption with only a centre x no longer jumps to the middle; the karaoke's sung and next lines no longer overlap (libass puts Burmese lines 1.72–2.18 em apart, not 1.3), nor do the title cards.
- **Move the captions**: Movie Recap, Dubbing, Subtitles, Music Video lyrics and Shorts have Position: Auto (the tool's own place) / Bottom / Middle / Top, ← ↑ ↓ → nudges of 1 % of the frame, Reset, and Move on the preview (drag the picture; a drag that ends close to the place snaps back to it). The place is saved in the project, in caption presets and in Brand Kits; the preview, Exact frame and the export draw it the same, always wholly inside the frame, with the lines fitted where they land. Shorts keep the source tool's place unless moved on the Shorts card, and a Short's file name carries its place.
- **Subtitles caption style**: Video with subtitles has Dubbing's caption style card (presets, colours, Small–XL or a custom size, outline, box) instead of Clean / Boxed / Outline and S / M / L; an older project's look and size come back as that style.
- **Preview = render**: box padding and the automatic outline are the same in the preview and the export for every font, the preview draws one box per line as libass does, Movie Recap's and Music Video's custom outline follows the output size as Dubbing's does, and the Dubbing, Subtitles and Music Video previews follow a caption's centre x.
- **Letters the font has not**: a Chinese, Japanese or Korean letter, or ♪, in a burned caption came out as a box on Android (its ffmpeg has no font fallback); the burn now copies a font that has it (Settings fonts, built in, then the phone's own) and names it, at its own size; when none has it, the burn stops and says which letters. English in Noto Sans Myanmar (which has no Latin letters) is no longer drawn almost twice as large.
- **Burn choices are kept**: Dubbing's and Quick Dub's lines and length, and Subtitles' caption style, lines and length, are saved in the project; Shorts use the project's lines and length and sit on the band below a landscape picture inside the safe area.
- **Line too long** in the subtitle editor measures the line (`subtitles.maxLineEm`), so a Burmese line is no longer flagged early; Movie Recap's text layers are sized by the same measure.
- **Smart Fit speed and slow motion on any system language**: on a phone or computer set to Burmese (or a language that writes 1,5), a render that sped up a voice or slowed a clip failed; ffmpeg now always gets 1.5.
- **Background image without a picture**: choosing Background image before picking a picture closed the app; the preview now shows black bars, as the render does, until a picture is chosen.
- **Crash report on Android**: when the app could not start its parts, it closed again at every launch without showing why; it now shows the saved report and Self-test.
- **Large files on Android**: picking a big movie froze the app while it was copied (and could show "isn't responding"); the copy now runs in the background.
- **AI jobs in the background on Android**: when Android refused to start the next queued AI job in the background, it stayed "Queued" forever; it now pauses with the reason and Resume continues it.
- **Delete permanently waits for renders on the computer**: a project could be deleted while its render was still writing on Windows and Linux; it is now refused as busy, as on Android.
- **Closing the computer app stops its work**: closing Auto Flow during a render left ffmpeg running in the background; closing now stops the render (and removes its unfinished file) and stops AI jobs, which go on the next time the app opens.
- **Lighter preview on Android**: the paused Movie Recap preview kept copying the same picture 25 times a second; it now copies only new pictures, so the phone stays cooler.
- **Tiny widths**: a segmented choice or the subtitle cue strip squeezed to almost nothing (while a panel opens) could close the app; they now just draw nothing.
- **Synced lyrics past the song end**: Music Video storyboard could stop with an error when a synced line started after the song's end; such a line no longer moves a section.
- **Voice recording on the computer**: a recording that could not be written (disk full, no permission) was shown as saved; it now says so.
- **Tools end cleanly**: a tool that read its input waited until its timeout, a tool's pipes stayed open after it ended, and a very long timeout ended a run at once; all three are fixed.
- **Cancel during measuring**: a cancel during the loudness measurement or the Edge voice decode was read as a failure; it now stops the work as a cancel.
- **On-device model download**: a half-downloaded model the server would not resume kept failing with HTTP 416; the next try now starts it again.
- **Recap caption fit**: Movie Recap's captions get the Lines (1 / 2) and Length (Short / Long) chips of Subtitles, Dubbing and Music Video; by default 9:16 and 1:1 show two Long lines and 16:9 one Short line, and a caption preset keeps the choice.
- **Config only**: the Render package card makes a package without the big videos (it says it is not a backup); Open package asks for them and checks each by size and length, and `AutoFlow --render` takes them with `--source`.
- **Chatbox AI**: Settings → AI & keys says, behind the Chatbox AI card's ⓘ, that Chatbox AI answers only text and Transcribe, and that burned-in subtitles read by AI, Watch and Gemini voices always use the Gemini key; the Transcribe note moved there too. A warning line shows only while Chatbox AI is chosen and no Gemini key is saved.
- **Quick tool tiles**: on Home, Quick Subtitles and Quick Dub are the Subtitles (blue) and Dubbing (amber) tiles with one shared Lightning badge in the corner, instead of two plain buttons.
- **Text clean-up**: the newest screens say less: the Source card has no later-update tile when the film has sound, and the read-the-picture result says that signs and titles can come in; how voice speed and speaker voices work, how Shorts ideas and Shorts (9:16) pick their clips, what the Watch test run found for the two speeds, what Watch Mode changes in a quick recap, and which on-device models are downloaded with their licences now sit behind an ⓘ; the Watch confirm drops its repeat of the upload notice. Empty states, errors, costs and warnings stay.
- **Cost before every AI run**: Write script, Translate, Speak (Voice & Audio, Dubbing, Speak all and one block with a Gemini voice), Shorten, Generate storyboard, Regenerate all, a new take, Rewrite affected shots and Suggest timings now show ≈ tokens and requests on their confirm, from the prompts they would send and the rates in `config/models.json`; Edge voices and Manual AI show none.
- **Renders in the background**: when Android stopped a render (6 hours a day in the background, battery saver, the phone's app sleep) it started the whole render again; it now ends and says why, and a render cut off by closing the app says so and leaves no unfinished file. The foreground check looks again on phones that report late, a computer that slept no longer ends a render as timed out, and Quick Subtitles and Quick Dub wait before their next step while the app is in the background, with a notification that opens the project.
- **Multiple Gemini keys**: Settings → AI & keys holds up to five Gemini keys, used in order. A key at its daily limit hands the work to the next one, a per-minute limit waits on the same key, a key Google refuses is marked and skipped, and each key's requests today are shown. Watch uploads the video again for another key, and when every key is at its daily limit the job pauses until midnight Pacific with Resume.
- **New app icon**: Auto Flow now shows the owner's logo as its icon: the Android launcher (also as a themed icon), the Windows installer, Start menu and taskbar, the Linux menu and the window's title bar.

## v1.0.1

- **Home no longer crashes on a computer**: on Windows and Linux, going back to Home (for example from Dubbing while Gemini speaks) could close the app with "Can't represent a width of 0 and height of 2147483647" once a project in Continue editing had a picture. The cards' picture now takes its size from the card only.
- **Crash log**: on Windows and Linux an error the app did not catch is saved to `~/.autoflow/logs/crash-<time>.txt` (the newest 10 are kept) before the error box, so a crash can be read later.
- **No more Fake AI switch**: the app always uses the real AI services. A fresh install now asks for a Gemini key on Home instead of answering with offline samples; Manual AI and Edge voices still work without a key. Check everything, the update check and the daily model list no longer skip anything in an offline mode. A settings file that still has the old switch loads as before.

## v1.0.0

- **v1.0.0 packages** version 1.0.0 on Android, Windows and Linux; a Linux `.deb` beside the Windows installer (CI installs, launches and removes it); the v1.0 QA checklist (`docs/V1-QA.md`) beside every package; the third-party list (`docs/THIRD-PARTY.md`, in both apps as `licenses/THIRD-PARTY.md`); the release notes in `.github/release-notes.md`. The APK is now the release build — not debuggable, the same stable key, `autoflow-1.0.0-<sha>.apk`. Dubbing stays at 10 min (the token-cost gate did not pass) and Pyidaungsu is confirmed open source. Home's Quick tools card shows only Quick Subtitles and Quick Dub.
- **Recap script parts fit your connection**: ✨ Write script now times every real answer and, for long recaps, makes each part as long as your key and model can answer in about 50 seconds — bigger parts (fewer requests) when Gemini is quick, smaller ones when it is slow, so a part does not run into the 2-minute limit. The first long recap starts with 5-minute parts, as before, and adjusts after the first answer. Works the same on Android, Windows and Linux.
- **Paused preview shows the right picture**: on Windows and Linux, moving the paused Movie Recap preview back a little (or opening a layer edit) could keep showing the old picture, because VLC sometimes shows a wrong picture after a jump made while paused. The app now asks VLC twice and shows only the second answer (about 0.1 s later). On every platform the layer-edit preview also waits for the new picture instead of briefly showing the old one.
- **Long recap scripts**: ✨ Write script now writes a long recap (more than 10 min of picked scenes) in parts of about 5 min, each told the story so far, instead of one huge request that could be cut off or time out. A part that is too long is split again by itself. If Gemini stops half way, the finished scenes are kept and the next ✨ Write script continues from them; the Story only changes when every scene has its text. Answers are matched by scene number, so a reordered answer is fine and a missing or doubled scene is caught. Works the same on Android, Windows and Linux.
- **Keyboard shortcuts behind ⌨**: on a computer the shortcut lines under Movie Recap, Dubbing and the Music Video shot sheet are now one small keyboard button that lists the keys. The Render package and Chatbox AI model notes moved behind ⓘ.
- **Cleaner Dubbing, Subtitles and Music Video**: the long notes under Hide things, Sound, Export options, Line length, Safe area, Section dissolve, Title / end cards, Scene language, Characters and the story outline moved behind small ⓘ buttons. "Karaoke needs synced timings" and other states stay on screen.
- **Cleaner Movie Recap**: long notes under Split, movie clips, the speak-as field, layers, Exact frame and the preview moved behind small ⓘ buttons; notes that only repeated what the screen shows are gone. Errors, empty states and cost confirmations stay.
- **Custom recap length**: Movie Recap's target length has a **Custom** chip after 1 / 3 / 5 / 10 min — type any whole number of minutes (up to 999) for a long recap. It works on the Source step, in Classic Recap and in Home's Quick Recap.
- **Cleaner Library**: the explanations under each section moved behind one ⓘ button next to the "Library" title. "All" no longer lists empty Voices, Pronunciation, Music or Fonts sections (their chips still open them). A Brand Kit shows its watermark picture and "Caption style · Watermark" instead of a long file name, and the button reads "Save as Brand Kit…". Saving a kit again no longer makes its file names longer.
- **Cleaner Home**: Home no longer shows the AI provider line while AI works — only a small warning when AI is not ready (tap it to open Settings). The greeting under "Auto Flow" and the "tools in a project" note are gone, and Continue editing shows its progress bar once a shot is accepted.
- **Home Quick Recap card**: on a phone the Quick Recap card is now as wide as Continue editing and Create, so the three line up edge to edge. The desktop Home is unchanged.
- **Audio files**: Voice & Audio's saved `.m4a` files are real sound files now — phones no longer list them as videos, and they can be picked again as a song; Save to Music keeps a `.wav` as `.wav`. On Android, Clean up sound's picker shows sound files as well as videos, a file from an app that gives no file name is still accepted, and a file of the wrong type says which types fit. Movie Recap and Dubbing music also take `.flac`.
- **Dubbing Brand Kit**: Style starts with a Brand Kit card — **Apply** sets a Brand Kit's caption style and watermark (or logo) on the dub in one tap, and **Save this look as a Brand Kit…** keeps this dub's caption style and watermark in the Library for the next dub or a Movie Recap.
- **Dubbing video size**: Export can make the dubbed video at 1080p or 720p instead of its own size — a smaller file that is quicker to send and upload. A size larger than the video is never offered.
- **Dubbing sound**: Style has a Sound card — **Louder between lines** keeps the original sound quiet only while the Burmese voice speaks and brings it back up between lines, and **Background music** (your own file or one from the Library, Quiet / Medium / Loud) plays under the whole video and gets quieter while the voice speaks. The preview plays it the way the export will.
- **Chatbox AI models**: Settings → AI & keys → Chatbox AI models lets you pick the model for text jobs and for Transcribe from the list Chatbox AI offers now (GPT, Claude, Gemini, Grok, DeepSeek …) and an Effort (Default / Low / Medium / High). The default models are updated (the old ones were removed by Chatbox AI and gave "HTTP 400"), and an error now shows what Chatbox AI said.
- **Glass look** (owner approved): Home, Projects and Jobs sit on a soft coloured background with see-through cards (tinted by the project's picture or type), glass buttons, chips and tiles and a lighter bottom bar. Home's Quick Recap box shows its title, Start Quick Recap… and Step-by-step; a finished render reads "Render · Export" in Jobs. Nothing new to tap; Library and Settings follow.
- **Render package**: every export screen has 📦 Render package — one project with only what its video needs (sources, current takes and subtitles, the font, the screen's choices and pronunciation fixes) as a zip (phone: also in `Download/AutoFlow/`, Share). Projects ▸ Open package opens it on another phone or PC; on a Linux server `AutoFlow --render pkg.zip --out out/` renders it without a window (ffmpeg on PATH; Linux app as the `autoflow-linux-x64-<sha>` CI artifact). See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md#render-package).
- **Preview in every tool**: on a phone the Recap steps have a ▶ button in the top bar that opens the live preview (✎ goes back to editing), and Android shows the first frame at once. Music Video has a Preview page (accepted shots, lyrics and the song; pending shots as a card), also on Export. Dubbing plays the current takes over the video with the lowered original and the captions on Script, Voice and Export. Subtitles export shows the burned subtitles over the video before Burn. Desktop previews stay silent.
- **Watch before render**: Movie Recap's live preview now plays the voice takes (at their fit speed) and the background music with the picture, before any render, and the phone's Export step shows that preview above Export / Preview. Movie sound, polish, ducking and loudness are heard in the render only; on desktop the preview stays silent.
- **Chatbox AI key**: Settings → AI & keys has a Chatbox AI license key under the Gemini key (Save / Test / Remove) and two choices — who answers Script, Translate, Shorten and Storyboard, and who answers Transcribe (Gemini or Chatbox AI; Gemini by default). Chatbox AI needs a paid plan and uses its points; voices stay Gemini / Edge.
- **Edge voices keep their own pace**: an Edge voice job sends 20 lines a minute (`tts.edge.rpm`) instead of Gemini's 3, so the time shown before Speak is shorter; when Microsoft answers "busy" (429) the job waits and Resume retries. Edge has no API key and no published limit.
- **Same progress card everywhere**: Subtitles Transcribe / Translate, Dubbing Voice / Shorten and Voice & Audio Speak show their AI job on the project page in the Movie Recap card — state, progress bar, live time and rate-limit wait — not only in Jobs.
- **Subtitles fit the frame**: burned Burmese subtitles in Dubbing and Subtitles export show at most 1 or 2 lines (Short / Long) at a time — a longer line is shown in parts one after another. Landscape videos start at 1 short line, portrait at 2. Dubbing export now also has Size chips.
- **Tools on by default**: `tools.subtitles`, `tools.voiceAudio` and `labs.dubbing` are now on in `config/features.json`, so the Home tiles Subtitles, Voice & Audio and Dubbing open on a fresh install (they showed "Planned" before). Self-test → Preview features can still turn them off.
- **Edge voices**: free Microsoft Edge Burmese voices Thiha and Nilar, no API key, as "Thiha · Edge" / "Nilar · Edge" chips next to the Gemini voices in Voice & Audio and Dubbing (flag `labs.edgeVoices`). Unofficial: if Microsoft refuses, the item fails visibly and Gemini voices stay available.

## v0.4.2

- **BLUR feather fix** (5A-4): `geq=lum` + a real 0–255 alpha fade; `LayerFfmpegRenderTest` renders with a real ffmpeg (#135).
- **Desktop Main dispatcher** (D-61): `kotlinx-coroutines-swing` in the desktop app; CI `desktop-smoke` launches the packaged app under Xvfb (#136).
- **Voice lock** (5A-1, D-35): one model per TTS call, first take sets the lock, busy model → job PAUSED, Burmese-only S5 list; `VoiceLockTest`, `ModelsConfigTest`, `RecapVoiceLockTest` (#137).

## v0.2.6

- **Watermark import UI** (5B-3, D-54): Recap → 5 · Fit check → "Set watermark…" lets you pick a PNG/JPG that
  appears in the bottom-right of every rendered frame. "Change…" and "Remove" manage it after it is set. The
  watermark file is also saved into the Brand Kit the next time you save it from Library.
- **Clean / Polish a take** (D-54): Recap → Voice → Clean tab → "✨ Polish" trims long pauses out of an already-
  recorded or spoken take so it matches the fit check length without re-recording.
- **Exit dialog bigger** (D-54): the "Exit Auto Flow?" dialog is now 85% of the screen width with larger text
  and full-width Exit / Stay buttons, so it is easy to tap on small phones.

## v0.2.5

- **Share-sheet → Inbox auto-navigate** (D-52 bug fix): sharing a file into Auto Flow now jumps straight to
  Projects → Inbox, so the file is immediately visible. Previously the app opened but stayed on the last screen.
- **Exit dialog on Back** (D-52 bug fix): pressing Back from the Home screen now shows "Exit Auto Flow?" /
  "Renders keep going in the background." instead of quitting silently. Exit calls `finishAffinity()` on Android.
- **Three-pane layout ≥ 840 dp** (5A-6, D-52): on wide tablets and desktop windows wider than 840 dp a compact
  60 dp icon-only rail (🏠 📁 📚 ⚙) appears alongside the content, leaving more room for the work area.
- **SmartFit SPEED** (5B-6, D-53): when a voice take runs over the scene length, Fit check can speed up the
  voice (up to 1.5×) using FFmpeg `atempo` chains, so the voice fits without re-recording.
- **SmartFit SLOW_VIDEO** (5B-6, D-53): alternatively, the scene video can be slowed down (down to 0.7×) using
  `setpts` so the voice and video end at the same time.
- **Brand Kit watermark render layer** (5B-3, D-53): when a watermark file is set it is composited as an IMAGE
  layer in the bottom-right corner (22 % wide, 14 % tall, 75 % opacity) of every rendered frame.
- **Per-chunk caption timing edit** (D-53): Recap → Voice → Speak tab shows Start / End time fields for each
  segment; tap Save to shift the caption burn-in timing without re-rendering the whole video.
- **QuickRecap stage list live** (5B-11, D-53): the stage list in Home → QuickRecap now updates in real time as
  AI jobs run (Speak All, TTS), showing state, items left, and ETA.

## v0.2.4

- **Brand Kit** (5B-3, D-51): Library → save the current project's caption style and colours as a Brand Kit;
  one-tap apply restores caption style and copies logo/watermark files into the project. Also save Brand Kit
  directly from Recap → 5 · Fit check.
- **Caption style presets** (5B-8, D-51): Library → save the current caption style as a preset; apply restores
  size, colour, and box. Also save from the Fit check's caption controls.
- **Library BGM picker** (5B-4, D-51): Library → Music → "Set as BGM" copies the track to the project and wires
  it into the Recap audio settings.
- **Two-pass loudnorm** (5B-4, D-51): when "Even loudness" is on, the render now runs a fast measure pass first
  (audio only) to get accurate LUFS numbers, then applies them in the main render. Falls back to single-pass
  when the measure pass fails.
- **Background image** (5B-2, D-51): Recap → 5 · Fit check → Space around the movie → "Background image" lets
  you pick a still image (PNG/JPG) that fills the frame behind the movie. The image is copied into the project.
- **Android WorkManager AI chain** (5A-5, D-51): AI jobs (Speak All / TTS) now run in a WorkManager foreground
  worker on the "ai" chain, separate from the render chain, so both can run at once and TTS keeps going with
  the screen off. The job resumes where it stopped after a process kill (each spoken segment is crossed off as
  it finishes).
- **Speak All — ETA before start** (5A-5, D-51): Recap → Voice → "Speak all" shows an ETA card ("N scenes,
  ~T min — Start / Cancel") before the loop begins, so the owner knows how many Gemini requests will be used.

## v0.2.3

- **Hide things on the movie** (5B-2, D-50): Recap → 5 · Fit check → blur boxes for the movie's own subtitles
  (bottom strip), a top strip and logos (top-left / top-right), Light / Strong blur, ▲ ▼ Taller / Shorter to move
  each box, and a frame of the movie with the boxes drawn on it. The boxes follow the movie at any video shape.
- **Space around the movie**: Black bars · Blurred movie · Colour, for a wide movie in a 9:16 video (Fill frame
  still crops instead).
- **Captions on the box**: with a bottom box, the captions sit on it (switch to turn off).
- **Caption style** (5B-8): Small / Medium / Large, White / Yellow / Cyan, and "Dark box behind the captions". The
  `.srt` uses the same lines as the burned-in captions.
- **Cut long pauses in new takes** (5B-4): Sound → switch; pauses longer than 0.35 s become 0.2 s when you record,
  import or speak a take, so the fit check shows the real length.

## v0.2.2

- **Built-in Burmese fonts** (D-49): Pyidaungsu and Noto Sans Myanmar (regular + bold) ship inside the app, so the
  app text, lyrics and captions show Burmese without adding fonts in Settings. Fonts added in Settings still work.
- **Jobs tab** (5A-5): lists everything that is running — finding scenes, writing the script, voice, storyboard and
  renders (with progress) — with Open and Cancel; the tab badge counts them. No more "not built yet".
- **Settings in Studio v2**: Home → ⚙ Settings. Home also lists recent projects (tap to open).
- **Project screens in Studio v2**: a project bar with ← Projects and chips for every screen (Movie Recap: Recap ·
  Export; Music Video: Input · Storyboard · Shots · References · Flow Handoff · Inbox · Export). Android Back steps
  back (Settings → project screen → project list → Home) instead of leaving the app.
- **Sound for Movie Recap** (5B-4): Recap → 5 · Fit check has "Clean up the voice" (on), "Even loudness −14 LUFS"
  (on), and background music (Add music…, Quiet / Medium / Loud, lower the music while the voice speaks). Applied
  when the video is rendered.

## v0.2.1 (bug fixes)

- **Old Movie Recap projects open again**: v0.2.0 migrated them to recap v2 on open, but the app still reads v1, so
  they failed with "schemaVersion 2; this app supports up to 1". Migration on open is off until the v2 reader lands;
  opening such a project puts `project.v1.bak.json` back (the v2 file is kept as `project.v2.json`).
- **Quick Recap names**: new projects are "Quick Recap", "Quick Recap 2", … instead of a timestamp.

## v0.2.0 (Phase 5 — Studio v2)

### New features
- **Studio v2 navigation** (5A-6): Home · Projects · Library · Jobs with bottom nav / rail / three-pane adaptive layout
- **AI Jobs** (5A-5): AiJob model, RpmPacer, AiJobStore — resumable AI pipelines with RPM pacing
- **Layer system** (5A-4): BLUR / IMAGE / TEXT / BORDER / BACKGROUND layers, LayerCompiler with ffmpeg filtergraphs
- **Library** (5A-7): BrandKits, Voices, Lexicon, Music, Fonts, Presets store
- **Live preview geometry** (5A-8): PreviewGeometry — drag, pinch, clamp, pixel conversion
- **Export pre-flight** (5B-9): PreflightCheck object with 7 blocking checks
- **Publish Kit UI** (5B-10): edit title / description / hashtags, copy each, share text file
- **Register & Lexicon UI** (5B-7): SPOKEN / WRITTEN chips, shared lexicon in Gemini prompt
- **Export quality picker** (5B-9): AUTO / 720p / 1080p / 1440p chips
- **Feature-flag toggles** (5A-3): Preview features section in Settings
- **Recap v2 migration** (5A-2): migration-on-open guard
- **Quick Recap model** (5B-11): `recap.quick` wizard stages (SCENES → DONE)
- **Subtitle tracks + Transcript** (5B-1): SubtitleTrack / Transcript models, `recap.subtitleTrack/transcript`
- **RecapRegister + Lexicon** (5B-7): SpokenText lexicon application, register in script
- **RecapV2 migration helper** (5A-2): `RecapMigration.migrateIfNeeded`

### Flags enabled in this release
- `studioV2 = true` (Studio v2 navigation and feature set)
- `quickRecap = false` (enabled per-device via Preview features)

### Internal
- `RpmPacer`: token-bucket rolling-60s RPM limiter
- `AiJobStore`: persistent job files at `filesDir/ai-jobs/<id>.json`
- `LibraryStore`: atomic save of library.json
- `PreviewGeometry`: pure geometry helpers for Compose layer overlay
- All new units covered by tests in `:core:check`
