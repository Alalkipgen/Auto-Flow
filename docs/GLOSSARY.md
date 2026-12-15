# Glossary

Plain names for Auto Flow's features and tools, and what the old work labels in code comments and
docs meant. Code comments, docs and commit messages use the names in the first tables exactly. A new
feature gets its name here first.

## Feature names

### Tools

| Name | What it does (one line) | Code (main file or class) |
|---|---|---|
| Movie Recap | Turns a movie into a narrated Burmese recap: source, story blocks, voice, style, export | `RecapV2`, `RecapModel` |
| Music Video | Turns a song into a storyboard, shot prompts for Google Flow, accepted shots and a lyric video | `ShotSpec`, `StoryboardModel` |
| Subtitles | Gets a video's subtitles (track, `.srt`, transcription or burned-in), edits, translates and exports them | `SubtitlesScreen`, `SubtitleDoc` |
| Voice & Audio | Text → voice, Clean up sound, Video sound and Separate voices and music, each a task of one project | `VoiceTool`, `VoiceAudioModel` |
| Dubbing | Replaces a video's speech with Burmese voices: Video, Dub script, Voice, Style, Export | `DubbingTool`, `DubRules` |
| Quick Recap | Home wizard over Movie Recap's own data and rules: movie → length → style, stops at Story for approval | `QuickRecap` |
| Quick Subtitles, Quick Dub | Quick Recap's pattern for Subtitles and Dubbing: one confirm card, one approval, then a draft export; on Android the run holds one foreground job so its steps go on in the background or with the screen off | `QuickRun`, `QuickRunService` |
| Tool projects | Subtitles, Voice & Audio and Dubbing projects: their own mode, name and first step | `Mode`, `DashboardModel` |

### Movie Recap

| Name | What it does (one line) | Code (main file or class) |
|---|---|---|
| Source card | First step of Recap, Subtitles and Dubbing: the video's facts and where the words come from, free ways first | `SourceCost` |
| Scene transcription | Sends only the audio of the picked scenes to be transcribed when a movie has no subtitles | `SceneTranscriber` |
| Story blocks | The recap script as a story of blocks, each with its own text, speech, take and source scenes | `RecapV2`, `RecapBlockEditor` |
| Write script | ✨ writes the recap script in parts matched by scene number, sized from the measured pace, resumable | `RecapScriptGenerator` |
| Script presets | Optional prompt modules for Write script (content, tone, hook), saved per recap | `ScriptPresetPrompts` |
| Custom length | A recap target length with no practical limit | `TargetLengthPicker` |
| Watch the video | Opt-in: Gemini watches a small copy of the film and writes a beat ledger the script is built on | `WatchProxy`, `BeatLedgerPass` |
| Watch proxy | One ffmpeg pass that makes the small copy Watch sends (low resolution, low frame rate, mono) | `WatchProxy` |
| Video upload | Resumable upload of the watch proxy to the Gemini File API, saved per chunk, sent again near expiry; a saved address or file name that is not the File API's own is never called | `FileStore` |
| Beat ledger | The film's beats, window by window, behind an approval gate; one resumable job per film | `BeatLedgerPass`, `BeatRules` |
| Beats card | Shows and edits the beat ledger; every edit is a new ledger that needs approval again | `BeatEdits`, `BeatLedger` |
| Watch script | One outline request over the approved beats, then Write script's parts; blocks keep their beats | `StoryOutlinePass` |
| Clip matcher | Code, not the model, picks one film range per block for its speech (its own take's length when it has one), snapped to cuts | `ClipMatcher` |
| Run budget | Settings → AI's token cap a run (off by default): every paid confirm card refuses a run past it, and a job pauses before the item that would pass it (Resume goes on) | `RunBudget`, `BudgetCheck` |
| Smart Fit | When a take is longer than its block: cut pauses, speed the voice, slow the picture, or shorten | `RecapFit`, `RecapFitCard` |
| Cut long pauses | Shortens long silences in a new take once, before Smart Fit | `SilenceTrim` |
| Freeze frame | Smart Fit choice: the block's movie plays as it is, then its last frame holds under the rest of the voice while the movie's sound fades out | `Clip.sourceDurationMs`, `FitRow.freezeMs` |
| Recommended fit | Smart Fit's choice for a block past its budget: Speed the voice within its limit, else Slow the picture to 0.8×, else Freeze frame for up to 1.5 s over, else Extend and shorten the text; the default of new projects, Apply recommended in older ones | `RecapFit.recommend`, `RecapV2.fitDefaults`, `FitRow.recommended` |
| Block lead | Where a Recap block's voice starts in its clip, 0–1 s (0.2 s by default), on the Fit card; the block's budget and fit follow it | `RecapV2.blockLeads`, `RecapV2.blockLead`, `FitRow.leadMs` |
| Film moment | A Recap block the owner marks (🎬 switch on its Script card): never spoken or captioned, its clips play the film's own sound at full level with 150 ms fades, the music goes down under it, and the live preview shows a marker | `RecapBlock.film`, `Clip.film`, `RenderCompiler.FILM_FADE_MS`, `RecapModel.setBlockFilm` |
| Budget (Smart Fit) | The voice a Recap block's scene holds: the scene less the voice's lead and the pause after it (0.4 s); the prompt, lint's Too long and the fit chip count against it (in syllables at the Voice pace) | `RecapFit.budgetMs` |
| Voice pace | A voice's measured syllables per second, learned from a project's current takes after Speak all and after a render; Recap's script budgets, lint's Too long and the clip matcher's estimate use it (3–5, rounded to 0.1) instead of 4; the Fit check shows it | `VoicePace`, `VoicePaceStore`, `RecapStory.rate` |
| ✨ Shorten for Recap | Smart Fit's last step: for a block no fit can hold (Recommended fit is Extend), the AI writes a shorter text of at most floor(syllables × room ÷ take × 0.95) syllables, shown old next to new and applied block by block; Speak as is cleared and the take goes stale | `RecapShortener`, `RecapShortenModel`, `RecapFit.roomMs`, `ShortenTarget` |
| Plot from Wikipedia | Find plot under the Recap summary: the owner searches English Wikipedia by title and year, picks one of up to five articles, and its plot goes into the summary with the source line, editable | `WikiPlot`, `WikiPlotModel`, `WikiGate` |
| Voice speed limit | How far a voice may be sped up to fit (Voice Bench): Kore, Puck, Thiha 1.05×, Nilar 1.15×, any other voice 1.00×; Dubbing and Smart Fit both use it | `VoiceSpeedLimits`, `DubRules.speedLimit`, `SmartFitConfig.limitFor` |
| Layers | Blur boxes, logo, watermark, title text, border and background over the picture, in order | `Layer`, `LayerCompiler` |
| Looks | Mirror, Zoom and Fill of the movie picture, and the 16:9 → 9:16 background (blur, image, colour) | `Look`, `BackgroundMode` |
| Caption style | Caption font, size, colours, stroke, box and place, shared by Recap, Dubbing and Music Video | `CaptionStyle` |
| Recap caption fit | Movie Recap's caption lines (1 / 2) and line length (Short / Long), the Subtitle fit chips | `RecapRender.captionFit`, `BurnFitChips` |
| Caption Fit | Caption lines broken by their measured width in the caption font: Long = the safe width, Short ≈ two thirds, less padding, outline and a bottom logo | `CaptionWidths`, `CaptionLayout.lines`, `CaptionChunks` |
| Caption Place | Where a caption block sits: Bottom / Middle / Top, nudged by 1 %, dragged on the preview, kept inside the frame | `CaptionPlace`, `CaptionLayout.block`, `CaptionPlaceControls` |
| Live preview | Plays the picture with layers, captions, voice and music before any render | `RecapTimeline`, `VideoPreview` |
| Preview before render | Every tool can be watched before its render, placed exactly as the export | `PreviewGeometry`, `DubExport` |
| Exact Frame | One frame rendered by the real export path, to check placement | `ExactFrame` |
| Frame-exact cuts | Every clip covers whole output frames from `round(start × fps)`, so the picture never drifts from the voice, captions and song | `RenderCompiler.frameAt`, `RenderCompiler.clipFrames` |
| Source sound alignment | A source video's sound placed on the picture's timeline: sound that starts after the first video frame is padded with silence, sound that starts before it is cut back to it | `SourceSound`, `MediaInfo.audioLeadMs` |
| Take onset | Where a Recap take's voice starts in its file (the silence before it) and how long it speaks; the export cuts the lead so the voice starts on its caption, and the fit counts the spoken length | `BlockTake.leadMs`, `BlockTake.speechMs`, `TakeOnsets` |
| Sync check | A finished video read back against the length it was made for: frame count, sound length and where the sound starts; a failure is recorded and shown as a warning, never a block | `SyncCheck`, `RenderResult.syncCheck`, `MediaProbe.streams` |
| Drift probes | The Sync check inside a video: the frames after the cuts nearest 25 / 50 / 75 / 100 % found among the output's own (a dub: its original sound against the source's); the largest drift is recorded and more than 2 frames warns | `DriftProbe`, `SyncCheck.maxDriftMs`, `MediaTaskJob.syncSource` |
| Output frame painter | Paints the paused output frame natively (Looks, fit, background, layers, captions) for the preview | `RecapFrames` |
| Pre-flight check | What would make an export wrong (no voice, stale take, captions over a logo, quality warnings) | `PreflightCheck` |
| Publish Kit | Title, description, hashtags, chapters and thumbnail next to the export | `PublishKit` |
| Speak all | Voices every block that has text and no current take, as one resumable job | `VoiceBlock` |
| Shorts | Export → Shorts in Movie Recap, Subtitles and Dubbing: rule-based clips, 9:16, captions, blurred fill | `ShortPicks` |
| Shorts ideas | A card under the approved beats that lists Shorts clips from beat importance, with Copy times | `Highlights` |
| Save clip | Copies one Shorts idea's stretch of the film as it is, on the media task queue | `ShortClip` |
| Remove the movie's voices | Recap's sound under the narration keeps only the film's music and effects | `RecapAudio.removeVoices` |

### Music Video

| Name | What it does (one line) | Code (main file or class) |
|---|---|---|
| Flow handoff | Copies each shot's prompt and references for Google Flow, and takes the made video back; no automation of Google's pages | `FlowHandoffModel` |
| Manual handoff | Reference images made by hand in AI Studio or Flow from a copied prompt | `ImageDialect` |
| Character Bible | Each character written once and reused in every shot prompt | `CharacterBible` |
| Original lyrics | The song's own lyrics are the source of truth; scene text in Burmese, English or Both | `LyricsLanguage` |
| Scene language | Storyboard scenes in Burmese, English or Both in one request | `ShotSpec.sceneAltMy` |
| Write it myself | ✎ A storyboard written without AI, lyrics attached exactly or marked estimated | `ShotLyrics`, `WorkflowRules` |
| Lyrics changed | A banner and three choices when lyrics change after the storyboard | `LyricsStale` |
| Lyric timing | The song's line timings: tapped, or ✨ suggested by Gemini against the known lines | `LyricTimings` |
| Snap cuts to beat | Moves shot cuts onto the nearest beat | `Project.snapToBeat` |
| Story outline | The analysis also returns a short outline per section; one take sees its neighbours | `StoryOutline` |
| Similar shot hint | "Similar to #07", found without AI | `core/workflow/RepeatCheck.kt` |
| Style & Preview | Lyric style, place and safe area; the preview equals the export | `MusicVideoPreview` |
| Song fades and dissolve | Song fade in / out, volume and a section dissolve that keeps the timing | `ProjectRender` |
| Two-language captions | Original, Original + translation, or Translation only; the translation is sent only after a confirm card | `MvCaptions` |
| Title card and karaoke | A title / end card and line karaoke on the lyric video | `ProjectRender`, `SafeArea` |
| Shot sheet | One sheet per shot: storyboard text, prompt, references, Flow handoff, video versions, accept | `ui/shotsheet/`, `FlowHandoffScreen` |
| Prompt staleness | A compiled prompt records its inputs; it is stale when one no longer matches | `Stale`, `CharacterHash` |
| Shot approvals | A shot whose spec changes loses only its storyboard approval | `ShotStatus` |

### Subtitles

| Name | What it does (one line) | Code (main file or class) |
|---|---|---|
| Subtitle document | The saved subtitles (`st`), one immutable version per change | `SubtitleDoc`, `SubtitleCue` |
| SRT import | Imports an `.srt` file, names its encoding and warns about Zawgyi | `SrtImport` |
| Whole-video transcription | Transcribes a whole video in chunks cut at pauses, with a confirm card, resume and retry | `MediaChunks`, `VideoTranscriber` |
| Subtitle editor | One list of lines with timing, text, undo / redo and restore after a restart | `SubtitleEditor`, `SubtitleEditorModel` |
| Subtitle translation | Translates lines in validated batches; edited lines are kept | `SubtitleTranslator` |
| Subtitle export | Saves the `.srt` of a saved version | `SubtitleExport` |
| Burn subtitles | Video with subtitles: one ffmpeg command with a look and size | `SubtitleBurn` |
| Check one frame | Renders one line's middle frame with the burned subtitle | `SubtitleBurnModel` |
| Subtitle fit | Burned subtitles fit the frame: lines and line length from the frame by default | `BurnFitChips` |
| Read burned-in subtitles | Reads subtitles drawn into the picture: stacked bottom strips, only where the subtitle changes | `GeminiOcrProvider`, `SheetOcr` |
| On-device choices | A model's verdict per language from `config/models.json`: the default, or a choice after Gemini (labeled when below the bar, with its bench score) | `OnDeviceOffer`, `GateScore` |
| On-device OCR | Reads burned-in subtitles on the device (PP-OCRv5 mobile): the Chinese default, a labeled choice for English (On-device choices) | `OnDeviceOcr` |
| Speech model per language | The on-device transcriber picked per language: of the speech models whose gate lists it, the best verdict (SenseVoice, Parakeet, omnilingual CTC by `kind`); the Transcribe card's language picks which pair is downloaded | `OnDeviceCatalog.asrFor`, `SpeechOnDevice.use`, `SherpaSpeech` |
| Speech choices | The speech models offered for one language, smallest first (at most three: Light, Balanced, Best), each a chip beside Gemini; the picked one is downloaded and heard with | `OnDeviceCatalog.asrOptions`, `SpeechEngineChoice`, `SpeechOnDevice.use(lang, model)` |
| Platform split | Android lists an on-device model only when its gate's peak memory is at most 3 GB; Desktop lists every model, and of the programs only its own system's | `OnDeviceModel.ANDROID_MAX_PEAK_MB`, `OnDeviceCatalog.forPlatform`, `OnDeviceMaxPeakMb`, `OnDeviceOs` |
| Detail sheet | Behind an on-device card's ⓘ: each gated model's accuracy per language (plain words, bar, Gemini, timing, test set), needs, fit on this device, speed, the phone figures once measured and the page it was measured on, all from `config/models.json` | `ModelDetail`, `GateScore`, `OnDeviceModel.minutesPer10Min`, `PhoneFigures` |
| Long reads, short lines | A transducer reads up to 20 s at once; a line over 8 s is split at its token times; a line starts at its first token | `VadTuning.forKind`, `SpeechCuts.split` |

### Voice & Audio, voices and Dubbing

| Name | What it does (one line) | Code (main file or class) |
|---|---|---|
| Text → voice | Voice & Audio's speech from text, in parts, saved as m4a or wav | `VoiceSpeakJob`, `VoiceJoin` |
| Clean up sound | Reduce noise, cut pauses and loudness for a sound or video file, with before / after | `VoiceCleanModel`, `AudioFilters` |
| Speech denoise | Reduce noise → Speech: ffmpeg's `arnndn` with RNNoise's model, shown only where it can run | `Denoise` |
| Video sound | Sound only, replace or add on top; the video stream is copied | `VideoSoundModel` |
| Separate voices and music | Splits a file's voices and music on the device | `VoiceTool.TASK_SPLIT` |
| Voice removal | The on-device separation (Spleeter 2-stem) as a render-queue task; models on request, memory and storage checked first | `VoiceRemoval` |
| Elder voice | An older-sounding tone made by an ffmpeg chain on the take, loudness kept and peaks limited | `VoiceStyle`, `VoiceTakes.ELDER` |
| Voice lock | The exact voice (model, voice, language) a take was made with; changes ask before re-speaking | `VoiceLock` |
| Voice sources | Recorded, spoken by a voice service, or imported | `VoiceSource` |
| Teleprompter | Recording with the current line big and the next one small | `RecapVoiceCard`, `VoiceRecorder` |
| Gemini voices | Gemini TTS with its candidate models from `config/models.json` | `GeminiTtsProvider` |
| Edge voices | Microsoft Edge's "Read aloud" voices (Thiha, Nilar) with no key, at their own pace | `EdgeTtsProvider`, `EdgeToken` |
| On-device voices | The Nara Mini Burmese voices (Shoon the default once downloaded; Thazin, Ko Banyar, Htet Myat choices), free and offline, one ≈ 190 MB voice downloaded from the picker at a time | `OnDeviceVoices`, `NaraMiniVoice` |
| My voice | A Burmese voice cloned on the device from the user's own 10–30 s clip (VoxCPM2 through the voice program): a ⚠ choice after the other on-device voices, Desktop only, after the consent line; the clip stays on the device and Remove deletes it | `MyVoice`, `MyVoiceCard`, `ClonedVoice`, `CloneLevel` |
| Word timing | When each syllable of a take or a transcribed line is heard: Edge's word boundaries, else (a Burmese take) the tokens the on-device speech model hears in it, else the take's pauses matched to `။ ၊ ,`, else the on-device transcriber's tokens, else syllables spread by their shape; mapped back onto the written text; kept next to the take as `<take>.words.json` | `WordTiming`, `WordSpan`, `TakeWords`, `WavWords`, `SpokenMap` |
| Word karaoke | A project switch (off by default): each syllable of a burned caption lights up when it is heard, in `\k` steps, never inside a syllable; Subtitles in the spoken language, Dubbing, Movie Recap and Music Video lyrics; the preview draws the same steps | `WordKaraoke`, `KaraokeStep`, `Overlay.karaoke`, `ProjectSettings.wordKaraoke` |
| Voice cards | A Library card per character: voice, style, speed; reused across projects and speakers | `SavedVoice` |
| Dub script | The video's lines translated into what the dub says, approved before Voice | `DubScriptModel` |
| Dub line timing | A Dub script line's ⋯ menu: Start / End, Move line, Shift times, Undo; keeps the approval and the takes | `DubLineTiming`, `DubRules.timingHash` |
| Voice offset | Where a Dub line's voice starts against its time, −1 s to +2 s, never into the voice before it; in the line's ⋯ menu, kept out of the approval | `DubbingTool.voiceOffsets`, `DubRules.effectiveStartMs`, `DubRules.places` |
| Shorten | ✨ Shortens dub lines that are too long for their time, with approval | `DubShortener` |
| Dub mix | Mixes the takes over the original sound, in stems of 50 cues | `DubMixer` |
| Original sound | Under the dub: Lower, Mute or Remove voices | `DubOriginal` |
| Duck | The original and the music go down while a line is spoken | `DubDuck` |
| Dub Style | Dubbing's Style step: caption style, blur boxes, watermark and logo, sound, Brand Kit | `DubStyleStep` |
| Video size | Export size Original, 1080p or 720p | `DubExport` |
| Dub speakers | A speaker registry on the dub and a speaker on each line; nothing written while unset | `DubSpeaker` |
| Find speakers | ✨ A resumable job that suggests who speaks each line from the line's sound only | `SpeakerPass` |
| Multi-voice dubbing | Each speaker's voice in the take key, one job at the slowest pace, loudness evened | `DubSpeakers`, `VoiceSpeed` |
| Pronoun rules | Speaker → listener pairs keep one register; the dub's "I" and "you" are checked | `PronounConfig` |
| Dub auditor | One ID-locked check per chunk for meaning drift, pronoun mismatch, Latin and length | `DubAuditor` |
| Dub coverage | Coverage and overlap measured from the timelines and AudioCheck | `DubCoverage` |
| Dubbing length limit | The longest video Dubbing takes (`dubbing.maxSourceMs`) | `DubRules` |

### Burmese text and audio quality

| Name | What it does (one line) | Code (main file or class) |
|---|---|---|
| Lexicon | Pronunciations applied to the speech text, whole words only unless "Also inside words" | `Lexicon` |
| Pronunciation suggestions | ✨ Suggests pronunciations for Latin words left in the speech; confirmed before use | `LexiconSuggester` |
| Numbers as words | Project switch Read numbers as words, for numbers that read one way only | `MyNumberWords` |
| Burmese lint | Warnings on Burmese lines (Latin, other script, Zawgyi, same ending, meta talk, too long …) | `BurmeseLint` |
| Fix flagged lines | ✨ Fixes the lines lint flagged, shown as before / after | `LintFixer` |
| Burmese text rules | Line breaks at syllables, no cut inside a syllable, spacing and punctuation | `BurmeseSyllables` |
| Built-in Burmese fonts | Pyidaungsu and Noto Sans Myanmar shipped with the app | `BuiltInFonts` |
| Spoken or written Burmese | The recap's register, and names kept as written | `register` |
| Story memory | Optional cast facts on the project's characters: confirmed = locked, suggested = hints | `StoryMemoryCard` |
| AudioCheck | Measures a take or mix with ffmpeg and judges it by plain rules | `AudioCheck`, `AudioChecks` |
| Read back | Transcribes a take and compares it with what it should say | `ReadBacks` |
| Timing by eye | Sound bars and line marks under a line's times | `TimingView` |
| Adaptive silence | A measured silence floor for transcription chunks, opt-in | `ToolsConfig.silence` |
| Quality warnings | Lint, numbers and AudioCheck findings in the pre-flight check | `PreflightCheck.Quality` |
| Validate and repair | Every ID-locked AI answer: ask → validate in code → repair only what is invalid | `IdAnswers` |

### AI and on-device engines

| Name | What it does (one line) | Code (main file or class) |
|---|---|---|
| Translate with a chat app | Lines out as `.srt` for a chat app, the Burmese back into the same lines | `ChatTranslate`, `docs/specs/vm-work.md` |
| On-device translate | A translation model run on the device, for One-trip dub on a VM (planned, gated) | `docs/specs/vm-work.md` |
| Capability router | The one place that picks who answers each kind of AI work | `CapabilityRouter` |
| Model config | Model names, candidates, limits and costs in `config/models.json`, never in code | `ModelConfig` |
| Model fallback | A text model that fails or is retired falls to the next candidate; voices never change silently | `GeminiTextProvider` |
| Gemini keys | Up to five Gemini API keys used in order, each kept inside its own limits; a long per-minute wait goes to the next free key, and a key still cooling after a per-minute 429 is passed over while another key may ask | `GeminiKeys` |
| Saved Gemini marks | The day's daily limit, no free quota and spent marks and refused keys, kept across restarts by a 16-hex print of each key (never the key) | `GeminiMarksStore` |
| Remote model config | Reads the repository's `config/models.json` once a day, checked by schema and host list (each link read as the HTTP client reads it) | `RemoteModelConfig` |
| Chatbox AI | A Chatbox AI key as a second service for text and transcription; model and effort in Settings | `ChatCompletionsWire` |
| Cannot hear audio | A Chatbox AI model that answers "does not support audio": the next model transcribes, and it goes last in the Transcribe chain for the session — never in the text chain | `RetiredModels.NO_AUDIO` |
| Refused extras | The effort or JSON mode a Chatbox AI model refused this session: left out of its next requests, so it is asked once | `ChatCompletionsWire.refusedExtras` |
| Manual AI | Copy the request, paste the answer: any text step without an API call | `ManualRun`, `ManualTextProvider` |
| Prompt set | The one prompt set (v2) for Recap script, Dubbing and Subtitles translation, in our own words | `PromptsV2` |
| Prompt cache order | Prompts keep what a run shares first; every run logs the tokens read from cache | `AiResult.cachedTokens` |
| Model per task | Flash for every text task; Gemini text asks the configured thinking level | `ModelConfig` |
| Cost estimate | What a run will cost, shown on its confirm card and under each source option | `CostEstimate`, `SourceCost`, `RunCost` |
| Model prices | Published paid-tier US dollars per 1 M tokens of each model, in and out, for the dollar hints | `ModelPrices`, `PriceRate` |
| On-device engine | sherpa-onnx with one Java API on Android, Windows and Linux | `OnDeviceEngines` |
| Voice program | llama.cpp's `llama-tts`, the one other engine: a program the app runs per take like ffmpeg, for My voice only; one zip per system (Linux, Windows on x64), unpacked once into its model folder | `ClonedVoice`, `OnDeviceModel.PROGRAM`, `tools/llama-tts-pack.py` |
| On-device models | Pinned in `models.json`, mirrored on a release, downloaded on request, checked by SHA-256; Settings → Models lists each with its size and Remove | `core/ondevice/OnDeviceModels.kt`, `OnDeviceModelsManager` |
| Device fit | Before an on-device download: RAM against the models' measured peak, cores and free space → fits, may be slow, or not enough memory or space (download off) | `DeviceFit` |
| On-device transcription | Speech models + VAD on the device, offered per their gate verdicts (On-device choices): SenseVoice (Chinese), Nara SAR (Burmese), Parakeet (English), Qwen3-ASR 0.6B and 1.7B | `OnDeviceSpeech`, `OnDeviceVad` |
| Shared ONNX runtime | On-device OCR and separation run on sherpa-onnx's own ONNX Runtime through its C API | `SharedOrt` |
| Quality gates | Fixed pass / fail rules a feature must meet before it ships (transcription, OCR, separation, model, prompt, watch, cost) | `OcrGate`, `docs/perf/` |

### App, Library and Settings

| Name | What it does (one line) | Code (main file or class) |
|---|---|---|
| Home | Continue, Create and the Quick tools, only tools that work on this device | `HomeScreen` |
| Projects | All projects from the rebuildable project index | `ProjectIndex`, `DashboardScreen` |
| Removed projects | Remove → Removed projects → Restore or Delete permanently | `DashboardScreen` |
| Library | App-level Brand Kits, Voices, Lexicon, Music, Fonts and Presets, copied into a project when used | `LibraryStore` |
| Brand Kit | Logo, watermark, colours, font, caption style, layers, intro / outro; saved from a project, applied in one tap | `BrandKit` |
| Jobs | One list for long work: renders and AI jobs, with progress, cancel and history | `JobsScreen`, `AiJob` |
| Job cards | Each AI job also shows on its own project page | `JobRunCard` |
| Settings | Keys, voices, models, language and Diagnostics | `SettingsScreen` |
| Self-test | Settings → Self-test: runs the bundled ffmpeg (or Media3) on the phone and writes a report | `SelfTestRunner`, `SelfTestReport` |
| Check everything | One button that checks every saved key, the Gemini voice, Chatbox AI Transcribe with sound (when picked, also when it is the text model), Edge token, models, model files and storage | `CheckEverything` |
| Diagnostic report | A report without keys, to find a problem quickly | `DiagnosticReport` |
| Crash log | On the computer, an error nothing caught is saved to `logs/crash-<time>.txt` in the app folder (newest 10 kept) | `CrashLog` |
| Update notice | Reads the Download Page's `latest.json` once a day and shows a newer version on Home | `UpdateCheck` |
| One-tap update | Android downloads the new APK, checks its SHA-256 and signer and hands it to the system installer | `ApkUpdater` |
| Download Page | The public page with the packages, checksums, install steps and `latest.json`, built by the `pages` job | `site/`, `tools/site-build.py` |
| Link import | A pasted or shared link to a public YouTube, Facebook or TikTok video or a video file, downloaded into the project | `LinkImport`, `docs/specs/link-import.md` |
| Site status | `linkSites` in `config/models.json`: a remote stop with a message for a broken link site | `LinkSites` |
| Link dialog | The dialog behind **Pick a video** and Android's shared links: paste a link, look it up, download, or pick a file | `LinkDialogHost`, `LinkPicker`, `LinkDialog` |
| Site reader | Looks a link up through YFT's site extractors, signed out | `SiteLinkLookup`, `UrlExtractorHttp` |
| Ranged download | A link's file fetched in ranges of at most 10 MiB into a `.part` file that a later try goes on from | `RangedDownloader` |
| qjs program | quickjs-ng `qjs` 0.18.0 for YouTube's player script: `libqjs.so` in the APK, fetched on the computer | `QjsProgram` |
| App language | English and Burmese strings for every screen | `UiStrings`, `My` |
| Glass UI | The one design system on Android, Windows and Linux: theme tokens, glass cards, bars | `GlassControls`, `AutoFlowTheme` |
| App icons | Phosphor icons copied into the repository as Compose vectors | `AfIcons`, `tools/icons/` |
| Adaptive layout | Phone, medium and wide layouts: bottom bar, rail, sidebar and side panes | `ui/components/Adaptive.kt` |
| Sticky action bar | The bar at the bottom of each step with its main action and progress | `StickyActionBar` |
| ⓘ notes | Rules and explanations behind ⓘ; screens show state, not rules | `GlassInfo` |
| Section headings | The two heading sizes inside screens and cards | `Controls` |
| Thumbnail cache | Project and media thumbnails are cache, never project data | `MediaThumb` |
| Desktop extras | Right-click menus, keyboard shortcuts for existing actions and drag-and-drop | `ProjectShortcuts` |
| Media types | One table of media types; an m4a is a sound file; pickers by type | `MediaTypes` |

### Rendering, storage and release

| Name | What it does (one line) | Code (main file or class) |
|---|---|---|
| Render graph | One compiler from the render graph to an ffmpeg filtergraph, the same on every platform | `RenderGraph`, `RenderCompiler` |
| Android ffmpeg render | Android renders with a bundled ffmpeg; Media3 Transformer only when ffmpeg cannot run | `RenderExecution`, `Media3Fallback` |
| Caption rendering | Burmese captions in exports through libass, with a Skia overlay as fallback | `LayerCompiler` |
| Render queue | Renders as durable background work (WorkManager on Android) with progress and cancel | `RenderJobRunner` |
| Media task | One direct ffmpeg command on the render queue (burn, clip, clean up, separate) | `MediaTaskJob` |
| Android AI jobs | AI batches as WorkManager work that survives process death | `AiWorker` |
| Render package | One project with only what its render needs, to render it on another device | `RenderPackage` |
| Config only | A render package without the big videos; opening it asks for them and checks each by size and length | `ConfigOnly` |
| Two-trip dub | The VM transcribes, the phone translates and approves, the VM speaks and renders (planned) | `docs/specs/vm-work.md` |
| One-trip dub | One unattended VM run from transcribe to render, after On-device translate passes (planned) | `docs/specs/vm-work.md` |
| Open package over project | A package of an existing project replaces it (with a backup) or opens as a copy | `docs/specs/vm-work.md` |
| Package from any step | Package for VM from every tool step, with the next stage to run | `docs/specs/vm-work.md` |
| Sound in package | The left-out video's sound, aligned to the video and kept small, inside a package | `SourceSound`, `PackageSound`, `docs/specs/vm-work.md` |
| VM run | `AutoFlow --run`: a package's next stages headless with the phone's jobs and rules | `VmRunCommand`, `VmRun`, `docs/specs/vm-work.md` |
| VM render | The VM gets the video (`--source` or its link), checks it is the same and renders | `VmRender`, `VmLinkVideo`, `VmCopyCheck`, `docs/specs/vm-work.md` |
| Artifact store | Every artifact by content hash with a sidecar `.meta.json` | `ArtifactStore` |
| Project storage and backup | Where projects live on each platform, and backup / restore as a zip | `ProjectBackup`, `AppDirs` |
| Locked saves | A save based on an older version is refused, not merged | `CoreResult` |
| Project migration | Old projects open in the current format, or are recovered without losing saved work | `RecapMigration` |
| Forward-compatible data | Newer project data that an older app does not know is kept, not dropped | `ProjectCompat` |
| File system port | The small file interface `:core` owns (exists, list, read, durable write, atomic move, watch) | `core.io.FileSystem` |
| API key storage | DPAPI on Windows, Keystore on Android, and the same interface | `SecureStorage` |
| Desktop playback | Movie playback on Windows and Linux through an installed VLC (VLCJ), with paused seeks confirmed | `VlcPlayer` |
| Windows installer | The Windows EXE installer built with jpackage | `app-desktop/build.gradle.kts` |
| Linux package | The `.deb` package, built and installed like the EXE | `tools/linux-deb.sh` |
| Release APK | The released APK is the release build, signed with the stable key | `.github/workflows/ci.yml` |
| Third-party list | One list of third-party software inside both apps and the release | `docs/THIRD-PARTY.md` |
| Model mirror | A second copy of every `models-1` file in `Alalkipgen/autoflow-models`, tried with the same SHA-256 | `RemoteModelConfig`, `tools/models-mirror.sh` |
| Desktop source zip | The GPL source of the desktop packages, attached to every release | `tools/desktop-source-bundle.sh` |
| Toolchain | Kotlin, Compose, AGP and Gradle versions pinned as one set in `gradle/libs.versions.toml` | `gradle/libs.versions.toml` |

### Tests and benches

| Name | What it does (one line) | Code (main file or class) |
|---|---|---|
| Live AI tests | Desktop tests that call the real services, run by hand with a token cap | `live-ai.yml` |
| Voice Bench | Measures speech, speed and lyric timing of the voice services | `VoiceBenchLiveTest` |
| Speaker bench | Measures Find speakers' grouping and gender against fixed clips | `SpeakerBench` |
| Watch bench | Measures the beat ledger's coverage, tokens and cost on a freely licensed film | `WatchBench` |
| Watch levers | Cheaper watching tried behind switches: thinking, tokens by modality, ledger agreement | `WatchAgreement` |
| Cost bench | What each flow spends on a 10-minute reference | `CostBench` |
| Prompt eval | Compares prompt sets on a fixed eval set | `PromptEval` |
| OCR bench | Measures Read burned-in subtitles and on-device OCR | `OcrBench`, `OcrGate` |
| Transcription bench | Measures on-device transcription against Gemini | `AsrBenchLiveTest` |
| Separation bench | Measures voice removal on a reference film | `SeparationBenchTest` |
| Numbers gate | Checks Numbers as words on a fixed list | `NumbersGate` |
| Preview–export parity | Compose preview and ffmpeg export draw the same caption and layer cases within ±2 % | `NativeOutputParityTest`, `LayerMatrixFfmpegTest` |
| Reference renders | One render per flow with its AudioCheck report in CI | `.github/workflows/ci.yml` |
| Test fakes | Offline answers for every AI service, used only by tests; the app has no offline mode | `ai/fake/`, `fakeAiModule`, `FakesStayInTestsTest` |
| Android end-to-end runs | Each flow on Android with fakes for the AI and a real ffmpeg | `*AndroidGraphTest` |
| Link gate | A fixed list of links per site, looked up and downloaded by the desktop app's real import; 9 of 10 pass | `LinkGate`, `tools/link-gate/links.txt`, `--link-gate` |
| Live link checks | Weekly lookups of 2 links per site and today's YouTube player; never block a merge | `link-live.yml` |
| Solver vectors | YouTube player answers checked offline through `qjs` on every platform | `youtube-solver-vectors.json` |

## Old labels

Before v1.0.0 the plans gave every decision, question, step and feedback item a work label (`D-36`,
`Q-57`, `P11-4`, `F5`, `Group 3`, `🆕` …). The code and docs no longer use them; these tables say what
each label meant and which name above replaced it, for reading old commits, pull requests and issues.
"History only" means the item was a plan step or a choice later replaced, with nothing to name now.
A `§` reference (`§3.2`, `§F1`) in an old commit points to a section of a plan document that has
since been merged into the docs listed in [README.md](../README.md) and under Old documents below.

### Decisions (old docs/DECISIONS.md and the root DECISIONS.md, D-04 … D-231)

| Old label | What it was | Name now |
|---|---|---|
| `D-04` | Video generation by hand in Google Flow; no automation of Google pages | Flow handoff |
| `D-07`, `D-16`, `D-69` | Desktop playback through VLCJ and an installed VLC, pinned versions | Desktop playback |
| `D-08` | Android does not render (replaced by D-22 / D-23) | Android ffmpeg render |
| `D-10` | Model names, quotas and costs in config/models.json, never in code | Model config |
| `D-11` | Koin for DI, kotlinx.serialization for saved models | Toolchain |
| `D-12` | Burmese text for people, English for models; separate fields, never translated silently | History only (rule kept in DECISIONS.md) |
| `D-13` | Toolchain pinned as one set in gradle/libs.versions.toml | Toolchain |
| `D-14` | Reference images by hand from a copied prompt | Manual handoff |
| `D-15` | Text model fallback chain from config/models.json | Model fallback |
| `D-18` | The FileSystem port :core owns | File system port |
| `D-19`, `D-25` | API key storage (DPAPI on Windows, Keystore on Android); Android playback and storage choices | API key storage |
| `D-20` | The rebuildable project index ~/.autoflow/projects.json | Projects |
| `D-21` | A shot whose spec changes loses only its storyboard approval | Shot approvals |
| `D-22` | Android is a first-class target, equal to desktop | History only |
| `D-23` | Android renders with a bundled ffmpeg; Media3 only when it cannot run | Android ffmpeg render |
| `D-24`, `D-28` | CI builds an APK on every push; CI's pinned ffmpeg | History only (see docs/RELEASE.md) |
| `D-26` | Android renders as WorkManager work | Render queue |
| `D-27` | Android project storage and backup | Project storage and backup |
| `D-29` | Prompt staleness inputs | Prompt staleness |
| `D-30`, `D-31` | Lyric line timings, tapped or from Gemini | Lyric timing |
| `D-32` | Snap cuts to beat | Snap cuts to beat |
| `D-33` | Movie Recap scope: own or licensed footage | Movie Recap |
| `D-34` | Voice sources | Voice sources |
| `D-35` | TTS voice lock | Voice lock |
| `D-36` | Recap data v2: a story of blocks | Story blocks |
| `D-37`, `D-50` | Layer model; blur boxes and caption style on the v1 recap | Layers |
| `D-39` | Library | Library |
| `D-40` | UI v2 navigation: Home, Projects, Library, Jobs | Adaptive layout |
| `D-41`, `D-65`, `D-84`, `D-97` | Phase 5 / 7 flags and release steps, owner acceptance, Phase 9 visual-only rule | History only |
| `D-42`, `D-94` | Live preview with layers, voice and music | Live preview |
| `D-44` | Scene audio transcription | Scene transcription |
| `D-46`, `D-149` | Smart Fit and its limits from the Voice Bench | Smart Fit |
| `D-47` | Quick Recap | Quick Recap |
| `D-49` | Built-in Burmese fonts | Built-in Burmese fonts |
| `D-51` | Five Phase 5 features in one PR (Brand Kit, Android AI jobs, background image …) | the feature's own name |
| `D-52` | Bug fixes and the three-pane layout | Adaptive layout |
| `D-53`, `D-54`, `D-56`, `D-57` | v0.2.x fixes: Smart Fit, watermark, Clean take, output ratio, caption colours and size | Caption style, Brand Kit, Smart Fit (by context) |
| `D-58` | Section heading sizes | Section headings |
| `D-61` | Desktop Main dispatcher (coroutines-swing) | History only |
| `D-66` | Windows EXE installer | Windows installer |
| `D-76` | Whole-project end of life | Removed projects |
| `D-77` | Phase 7 tool projects | Tool projects |
| `D-78` | Forward compatibility of project data | Forward-compatible data |
| `D-79` | Subtitle document st | Subtitle document |
| `D-80` | Whole-video transcription | Whole-video transcription |
| `D-81` | Subtitle translation | Subtitle translation |
| `D-83`, `D-88` | Dubbing v1; a Dubbing project keeps its video and lines | Dubbing |
| `D-86`, `D-90` | Edge TTS instead of Azure; the rotating token | Edge voices |
| `D-87` | DubMixer mixes in stems of 50 cues | Dub mix |
| `D-91` | Burned subtitles fit the frame | Subtitle fit |
| `D-93`, `D-109` | Chatbox AI; its model and effort in Settings | Chatbox AI |
| `D-95` | Every tool has a preview before its render | Preview before render |
| `D-96` | Render package | Render package |
| `D-98` | Phosphor icons in the repository | App icons |
| `D-99` | Thumbnails are cache, not data | Thumbnail cache |
| `D-100` | Burmese text rules | Burmese text rules |
| `D-105` | Dubbing: six steps with Style, Next-step buttons | Dubbing |
| `D-106` | Caption style on Dubbing's Style, shared with Movie Recap | Caption style |
| `D-107` | Blur / colour boxes on Dubbing's Style | Layers |
| `D-108` | Watermark / logo on Dubbing's Style | Layers |
| `D-110` | Dubbing sound: the original louder between lines, background music | Duck |
| `D-111` | Dubbing video size on Export | Video size |
| `D-112`, `D-121` | Brand Kit in one tap on Dubbing and Music Video | Brand Kit |
| `D-113` | Music Video: the original lyrics are the source of truth | Original lyrics |
| `D-114` | Music Video scenes in Both languages | Scene language |
| `D-115` | ✎ Write it myself storyboard | Write it myself |
| `D-116` | Lyric changes after the storyboard | Lyrics changed |
| `D-117` | Shot timing from synced lyrics | Lyric timing |
| `D-118` | Story outline from the analysis | Story outline |
| `D-119` | "Similar to #07" without AI | Similar shot hint |
| `D-120` | Music Video Style & Preview | Style & Preview |
| `D-122` | Song fades, volume and section dissolve | Song fades and dissolve |
| `D-123` | Caption languages and lyric translation after a confirm card | Two-language captions |
| `D-124` | Title / end card and line karaoke | Title card and karaoke |
| `D-125` | Audio files: one table of media types | Media types |
| `D-126`, `D-127`, `D-224`, `D-231` | Home: Quick Recap card width, show state, working tools only, no explanation in Quick tools | Home |
| `D-128`, `D-130`, `D-131`, `D-132` | UI clean-up: rules behind ⓘ, shortcuts behind ⌨ | ⓘ notes |
| `D-129` | Custom target length | Custom length |
| `D-133`, `D-135` | Write script in parts, sized from the measured pace | Write script |
| `D-134` | Paused seek is confirmed; libVLC's wrong picture never shown | Desktop playback |
| `D-136` | Audio is verified without listening | AudioCheck, Read back |
| `D-137` | Proven patterns; one glass UI on three platforms | Glass UI |
| `D-138` | Lexicon whole-word matching | Lexicon |
| `D-140` | Ask → validate → repair for every ID-locked answer | Validate and repair |
| `D-141` | AudioCheck | AudioCheck |
| `D-145` | Voice Bench | Voice Bench |
| `D-146` | Read numbers as words | Numbers as words |
| `D-155` | Script presets | Script presets |
| `D-156` | Adaptive silence | Adaptive silence |
| `D-157` | Story memory | Story memory |
| `D-160` | Timing by eye | Timing by eye |
| `D-161`, `D-201` | Prompt v2 revised after the owner's reading; one prompt set | Prompt set |
| `D-162` | Speaker pass v1 and its bench | Speaker bench, Find speakers |
| `D-163` | Dub speakers registry | Dub speakers |
| `D-164` | Find speakers job | Find speakers |
| `D-169` | Dub coverage | Dub coverage |
| `D-170` | Multi-voice dubbing | Multi-voice dubbing |
| `D-171` | Watch Mode's proxy | Watch proxy |
| `D-172` | Watch Mode's upload | Video upload |
| `D-173`, `D-174` | Beat ledger pass and its job | Beat ledger |
| `D-175` | The Beats card | Beats card |
| `D-176` | Watch Mode's script | Watch script |
| `D-177` | Clip matcher | Clip matcher |
| `D-178` | Budget check before every request | Run budget |
| `D-179` | Quick Recap's Watch the video | Quick Recap |
| `D-180` | Cheaper watching benched behind switches | Watch levers |
| `D-182`, `D-198` | Manual AI; it ships without a flag | Manual AI |
| `D-183`, `D-184` | Shorts finder and the Shorts ideas card | Shorts ideas |
| `D-185` | Save clip | Save clip |
| `D-186`, `D-187` | Speech denoise with RNNoise | Speech denoise |
| `D-188`, `D-193` | Elder voice chain | Elder voice |
| `D-189`, `D-190`, `D-191`, `D-195` | Read burned-in subtitles: strips, sheets, Source card choice, changed strips only | Read burned-in subtitles |
| `D-194` | v1.0 final plan: ship or delete | History only |
| `D-197` | Prompt cache order and cached-token logs | Prompt cache order |
| `D-202`, `D-220` | Watch at 0.5 fps; a visible opt-in with no flag | Watch the video |
| `D-203` | Flash first for every text task | Model per task |
| `D-205` | On-device models pinned and mirrored | On-device models |
| `D-206` | sherpa-onnx is the on-device engine | On-device engine |
| `D-207` | On-device OCR on sherpa-onnx's ONNX Runtime | Shared ONNX runtime |
| `D-208`, `D-211`, `D-219` | On-device transcription gate; offered only where it passed; on-device first on the Source card | On-device transcription |
| `D-209`, `D-212` | On-device OCR engine and its gate | On-device OCR |
| `D-213`, `D-215`, `D-216`, `D-217` | Vocal separation, its fix round and the render-queue task | Voice removal |
| `D-221` | Long → Shorts in any project | Shorts |
| `D-222` | Character voice cards | Voice cards |
| `D-223` | Quick Subtitles and Quick Dub | Quick Subtitles, Quick Dub |
| `D-226` | Final cost check | Cost bench |
| `D-227` | v1.0.0 packaging: .deb and one release job | Linux package |
| `D-228` | Release notes and one third-party list | Third-party list |
| `D-230` | The released APK is the release build | Release APK |

### Open questions (Q-01 … Q-73)

| Old label | What it was | Name now |
|---|---|---|
| `Q-01` | Windows format: EXE installer | Windows installer |
| `Q-02` | Burmese text in exports: libass first, Skia overlay fallback | Caption rendering |
| `Q-07` | Sidecar naming <kind>_<hash12>.meta.json | Artifact store |
| `Q-08`, `Q-10` | When a prompt is stale | Prompt staleness |
| `Q-09` | Music Video song import and export open / share | Music Video |
| `Q-11` | Lyric line timings | Lyric timing |
| `Q-12` | Snap cuts to beat | Snap cuts to beat |
| `Q-38` | Default subtitle export text | Subtitle export |
| `Q-39` | Translation style: everyday spoken by default | Subtitle translation |
| `Q-41` | Dubbing maximum length | Dubbing length limit |
| `Q-44` | Zawgyi .srt | SRT import |
| `Q-45` | Edge voice token | Edge voices |
| `Q-54` | Field for the second scene language | Scene language |
| `Q-55` | Numbers as words off by default | Numbers as words |
| `Q-57` | Confirm above 300k tokens per run | Run budget |
| `Q-59` | Read-back thresholds | Read back |
| `Q-66` | Elder voice fix | Elder voice |
| `Q-73` | Separation fix round | Voice removal |

### Spikes and phases (old PLAN.md)

| Old label | What it was | Name now |
|---|---|---|
| `S1`, `S2` | Spikes: Gemini text and image on the free tier | History only |
| `S3` | Spike: Compose Desktop video playback with VLCJ | Desktop playback |
| `S4` | Spike: Burmese text in Compose and in ffmpeg overlays | Caption rendering |
| `S5` | Spike: Gemini TTS ("Test Gemini TTS" in Settings) | Gemini voices |
| `S6` | Spike: Android on-device rendering, shipped as the Self-test | Self-test |
| `S7` | Spike: Gemini Burmese lyric timing | Lyric timing |
| `S10` | Preview vs export: five caption / layer cases within ±2 % | Preview–export parity |
| `PLAN 1A`, `PLAN 1C`, `PLAN 1D`, `PLAN 1F`, `phase1`, `phase 3` | Phase 1 steps (core, render, Android file picking) | History only |
| `Phase 2` | Phase 2: quality (Character Bible) | Character Bible |
| `Phase 7` | Subtitles, Voice & Audio and Dubbing | Tool projects |
| `Phase 9` | UI Polish (visual only) | Glass UI |
| `Phase 12` | Speaker-aware Dubbing | Multi-voice dubbing |
| `Phase 15` | v1.0 final | History only |
| `Milestone D`, `Milestone V` | Phase 7 milestones | History only |

### Studio v2 (Phase 5: 5A-n, 5B-n) and its audit (F01 … F16)

| Old label | What it was | Name now |
|---|---|---|
| `5A-1` | TTS voice lock | Voice lock |
| `5A-4` | Layer model and compiler | Layers |
| `5A-5` | Android WorkManager AI chain | Android AI jobs |
| `5A-6` | Three-pane layout (≥ 840 dp) | Adaptive layout |
| `5A-7` | Library | Library |
| `5A-8` | Native output-frame painter | Output frame painter |
| `5B-1` | Source step | Source card |
| `5B-2` | Picture: blur presets, 16:9 → 9:16 with a background | Looks |
| `5B-3` | Brand Kit | Brand Kit |
| `5B-4` | Audio: Cut long pauses, loudness, music | Cut long pauses |
| `5B-5` | Voice in block context, teleprompter recording | Teleprompter |
| `5B-6` | Smart Fit speed / slow video | Smart Fit |
| `5B-7` | Spoken / written toggle, Lexicon before TTS, names list | Spoken or written Burmese |
| `5B-8` | Caption presets and chunk timing | Caption style |
| `5B-9` | Export quality and pre-flight check | Pre-flight check |
| `5B-10` | Publish Kit | Publish Kit |
| `5B-11` | Quick Recap | Quick Recap |
| `5B-12` | Music Video Shot sheet | Shot sheet |
| `5B-13` | Studio v2 Burmese copy | App language |
| `F01` | Audit: backup restore | Project storage and backup |
| `F02`, `F13` | Audit: v1 migration and recovery | Project migration |
| `F03` | Audit: a save lands in its own project | Locked saves |
| `F04` | Audit: locked compare-and-swap saves | Locked saves |
| `F05` | Audit: caption timing editor | Caption style |
| `F06`, `F10` | Audit: takes bound to their project; spoken text with the Lexicon | Speak all |
| `F07` | Audit: pre-flight checks | Pre-flight check |
| `F08`, `F12` | Audit: missing images refused; layers behind the picture | Layers |
| `F09` | Audit: two-pass loudness and silence trim | Cut long pauses |
| `F11` | Audit: resumable TTS | Speak all |
| `F14` | Audit: subtitle stream indexes | Source card |
| `F15` | Audit: Quick Recap's chosen length | Quick Recap |
| `F16` | Audit: a render writes beside the output, then renames | Render queue |

### Tools (Phase 7: S-n, V-n, D-0 … D-3, F-n, QT-n)

| Old label | What it was | Name now |
|---|---|---|
| `S-1b` | Subtitles route: Home tile, create on pick | Subtitles |
| `S-2a`, `S-2b` | Subtitle document; Source card (also Phase 15 Track S runs, by context) | Subtitle document, Source card, Android end-to-end runs |
| `S-2c`, `S-2d`, `S-2e`, `Track S` | Phase 15 Track S: Android runs of each flow | Android end-to-end runs |
| `S-3`, `S-3b`, `S-3c`, `S-3f` | Subtitle editor (S-3 in ci.yml is Track S's reference renders) | Subtitle editor, Reference renders |
| `S-4`, `S-4a` | Subtitle export | Subtitle export |
| `S-4b` | MediaTaskJob | Media task |
| `S-4c` | Video with subtitles | Burn subtitles |
| `S-4d` | Check one frame | Check one frame |
| `S-5`, `S-5a`, `S-5b` | Whole-video transcription | Whole-video transcription |
| `S-6`, `S-6a`, `S-6b` | Subtitle translation | Subtitle translation |
| `V-1`, `V-1d`, `V-1e` | Text → voice: parts and its job | Text → voice |
| `V-1b` | Edge voices | Edge voices |
| `V-1c` | Voice & Audio project | Voice & Audio |
| `V-1f` | Save m4a / wav | Text → voice |
| `V-2`, `V-2b` | Clean up sound | Clean up sound |
| `V-3`, `V-3b` | Video sound | Video sound |
| `D-0`, `D-1`, `D-1b` | Dubbing steps: measurements, Dub script | Dub script, Dub mix |
| `D-2`, `D-2b` | Dubbing Voice step | Dubbing |
| `D-2c` | Shorten | Shorten |
| `D-3`, `D-3a`, `D-3b` | Dubbing Export and its mix | Dub mix |
| `F-2` | Job cards | Job cards |
| `F-3` | Edge pace | Edge voices |
| `F-4` | Chatbox AI | Chatbox AI |
| `F-5` | Live preview plays the voice | Live preview |
| `F-6` | Every tool has a preview | Preview before render |
| `F-7` | Render package | Render package |

### UI Polish (Phase 9: P9-n, P9-Gn-n, Group n, VA-n, Q-1 … Q-3, D1 … D4, 🆕)

| Old label | What it was | Name now |
|---|---|---|
| `P9-0`, `P9-3`, `P9-4`, `P9-5a`, `P9-5b`, `P9-18` | Docs, buttons and chips, cards and rows, bars, desktop extras | Glass UI, Sticky action bar, Desktop extras |
| `P9-2`, `P9-2a` | Phosphor icons and the phone bottom bar | App icons |
| `P9-6` | Adaptive shell | Adaptive layout |
| `P9-7` | Thumbnails | Thumbnail cache |
| `P9-8`, `D1` | Home (mockup panel 1 and desktop D1) | Home |
| `P9-9`, `P9-9a`, `P9-9b`, `D2` | Projects (panel 2 and desktop D2) | Projects |
| `P9-10a`, `P9-10b` | Jobs | Jobs |
| `P9-11`, `P9-11a`, `P9-11b`, `P9-17a` | Movie Recap screens | Movie Recap |
| `P9-12a`, `P9-12b`, `P9-12c`, `P9-12d`, `D4` | Subtitles screens (desktop D4) | Subtitles |
| `P9-13a`, `D3` | Dubbing screens (desktop D3) | Dubbing |
| `P9-16` | Library | Library |
| `G2-13`, `G4-1`, `G5-8`, `Group 1 … Group 6`, `🆕` | Owner feedback plans per area (2 Recap, 3 Music Video, 4 Dubbing, 5 Subtitles, 6 Voice & Audio and Quick Recap); 🆕 marked a new item | History only (the screen's feature name) |
| `VA-1`, `VA-2`, `VA-3`, `VA-4`, `VA-5`, `VA-6` | Voice & Audio screen items | Voice & Audio |
| `Q-1`, `Q-2`, `Q-3` | Home's Quick Recap card and its first step | Quick Recap |

### Music Video (Phase 10: P10-n)

| Old label | What it was | Name now |
|---|---|---|
| `P10-1` | Original lyrics | Original lyrics |
| `P10-2`, `P10-2b` | Scenes in Both languages | Scene language |
| `P10-3` | Lyric captions up to about four lines | Caption style |
| `P10-4` | ✎ Write it myself | Write it myself |
| `P10-5` | Lyrics changed | Lyrics changed |
| `P10-6` | Shot timing from synced lyrics | Lyric timing |
| `P10-7` | Story outline | Story outline |
| `P10-8` | Similar to #07 | Similar shot hint |
| `P10-9` | Style & Preview | Style & Preview |
| `P10-10`, `P10-10b` | Brand Kit, song fades and dissolve | Song fades and dissolve |
| `P10-11` | Caption languages | Two-language captions |
| `P10-11b` | Title / end card and karaoke | Title card and karaoke |

### Quality, speakers and watching (Phases 11–14: P11 … P13, N-n, R1 … R12, T-n)

| Old label | What it was | Name now |
|---|---|---|
| `P11-1` | Lexicon matching | Lexicon |
| `P11-2`, `P11-2a`, `P11-2b` | AudioCheck | AudioCheck |
| `P11-3`, `P11-3b` | Read back | Read back |
| `P11-4`, `P11-4b` | Voice Bench and its numbers in config | Voice Bench, Smart Fit |
| `P11-5`, `P11-5a`, `P11-5b` | Numbers as words | Numbers as words |
| `P11-6`, `P11-6a`, `P11-6b` | Burmese lint | Burmese lint |
| `P11-6c` | ✨ Fix flagged lines | Fix flagged lines |
| `P11-7` | Pronunciation suggestions | Pronunciation suggestions |
| `P11-8a`, `P11-8d` | Prompt v2 | Prompt set |
| `P11-8b` | Prompt eval | Prompt eval |
| `P11-8c` | Script presets | Script presets |
| `P11-9` | Adaptive silence | Adaptive silence |
| `P11-10` | Validate and repair | Validate and repair |
| `P11-11`, `P11-11b` | Story memory | Story memory |
| `P11-12` | Quality warnings in pre-flight | Quality warnings |
| `P11-13` | Timing by eye | Timing by eye |
| `P12-0` | Speaker bench | Speaker bench |
| `P12-1`, `P12-3`, `P12-3a`, `P12-3b` | Speaker registry, pills and voices per speaker | Dub speakers |
| `P12-2` | Find speakers | Find speakers |
| `P12-4`, `P12-4a` | Pronoun rules | Pronoun rules |
| `P12-4b` | Dub auditor | Dub auditor |
| `P12-5` | Dub coverage | Dub coverage |
| `P12-6` | Multi-voice mix | Multi-voice dubbing |
| `P13-0` | Watch bench | Watch bench |
| `P13-0b`, `T1`, `T4a`, `T4b` | Watch levers: thinking, tokens by modality, ledger agreement | Watch levers |
| `P13-1` | Watch proxy | Watch proxy |
| `P13-2` | Gemini File API upload | Video upload |
| `P13-3a` | Beat ledger job | Beat ledger |
| `P13-3b` | Beats card | Beats card |
| `P13-4` | Story and script from the beats | Watch script |
| `P13-5` | Clip matcher | Clip matcher |
| `P13-6` | Cost and upload confirmation | Run budget |
| `P13-7` | Quick Recap's Watch option | Quick Recap |
| `N-9`, `N-9a`, `N-9b` | Burned-in subtitles to cues | Read burned-in subtitles |
| `N-11`, `N-11a`, `N-11b` | RNNoise denoise | Speech denoise |
| `N-12`, `N-12a`, `N-12b` | Shorts finder and card | Shorts ideas |
| `N-12c` | Save clip | Save clip |
| `N-14`, `N-14a`, `N-14b` | Manual AI | Manual AI |
| `N-18a`, `N-18b` | Elder voice | Elder voice |
| `R2` | Rule: every string in English and Burmese, the layout matrix 360 … 1024 dp | App language, Adaptive layout |
| `R4` | Rule: no listening | AudioCheck |
| `R5` | Rule: warn → preview → apply | History only (rule kept in DECISIONS.md) |
| `R6` | Rule: original text is never overwritten | History only (rule kept in DECISIONS.md) |
| `R7` | Rule: confirmed vs suggested | History only (rule kept in DECISIONS.md) |
| `R8` | Rule: AI calls only through :ai, validated in code, versioned prompts | Validate and repair, Prompt set |
| `R12` | Rule: prompts, rules and word lists in our own words | History only (rule kept in DECISIONS.md) |

### v1.0 final (Phase 15: F1 … F7, C-n, M-n, U-n, G-*, R-1 … R-7)

| Old label | What it was | Name now |
|---|---|---|
| `F1`, `F1b` | Step 1: baseline and the last quality flags | History only |
| `F2` | Step 2: cost work | Cost bench |
| `F2g`, `C-8` | Free-first source order | Cost estimate, Source card |
| `F2h`, `C-6` | One prompt set | Prompt set |
| `F2i`, `C-7` | Watch repairs only where needed | Beat ledger |
| `F2j`, `C-3` | Model per task | Model per task |
| `C-1` | OCR sends only changed strips | Read burned-in subtitles |
| `C-4` | Implicit cache order | Prompt cache order |
| `C-5` | Manual AI | Manual AI |
| `F3`, `F3c`, `G-ASR` | Step 3: on-device transcription and its gate | On-device transcription |
| `F3a`, `M-4` | On-device models: pin and mirror | On-device models |
| `F3b` | sherpa-onnx engine | On-device engine |
| `F3d`, `G-SEP` | Vocal separation and its gate | Voice removal |
| `F4`, `F4b`, `F4c`, `F4d`, `G-OCR` | Step 4: on-device OCR and its gate | On-device OCR |
| `F4a` | ONNX models on sherpa-onnx's runtime | Shared ONNX runtime |
| `F5` | Step 5: every built feature in its step, no flags | History only (the feature's own name) |
| `F6`, `G-COST` | Step 6: end-to-end runs and the final cost check | Android end-to-end runs, Cost bench |
| `F7` | Step 7: release (APK, EXE, .deb) | Release APK, Windows installer, Linux package |
| `G-MODEL` | Model gate | Model per task |
| `G-PROMPT` | Prompt gate | Prompt set |
| `G-WATCH` | Watch gate | Watch the video |
| `M-1` | Remote config | Remote model config |
| `M-2` | Update notice | Update notice |
| `M-3` | Model retire fallback | Model fallback |
| `M-5` | Check everything | Check everything |
| `M-7` | Diagnostic report | Diagnostic report |
| `U-1` | Source card: on-device first where it passed | Source card |
| `U-2` | Voice cards | Voice cards |
| `U-3` | Watch opt-in with no flag | Watch the video |
| `U-4` | Shorts | Shorts |
| `U-5` | Quick Subtitles and Quick Dub | Quick Subtitles, Quick Dub |
| `U-6`, `U-6a` | Voice removal | Voice removal |
| `U-6b` | Separate voices and music | Separate voices and music |
| `U-6c` | Dubbing → Remove voices | Original sound |
| `U-6d` | Recap → Remove the movie's voices | Remove the movie's voices |
| `U-6e` | Speech (RNNoise) with no flag | Speech denoise |
| `U-6f` | Elder tone chip | Elder voice |
| `U-6g` | Dubbing with speakers, no flag | Multi-voice dubbing |
| `U-7` | Home shows working tools only | Home |
| `R-1`, `R-5` | Rules: ship or delete; gate first | Quality gates |
| `R-7` | Rule: low maintenance, one code path per feature | Capability router |

### v1.0.2 on-device plan (the "Final Plan": G1 … G8, G-CLONE)

| Old label | What it was | Name now |
|---|---|---|
| `G1`, `G2` | Choice tiers, the Detail sheet and the four labeled choices | On-device choices, Detail sheet |
| `G3` | Nara SAR, on-device Burmese speech | On-device transcription |
| `G4a` | A default of 500 MB or less for speech in English, Japanese and Korean | On-device choices |
| `G4b`, `G4c` | Qwen3-ASR 0.6B and 1.7B (Whisper Large-v3 its unused fallback) | On-device transcription |
| `G5` | Nara Mini, on-device Burmese voices | On-device voices |
| `G6` | Device fit and model management | Device fit, On-device models |
| `G7` | Quick runs as one background job | Quick Subtitles, Quick Dub |
| `G8`, `G-CLONE` | Voice clone with VoxCPM2 and its gate | My voice, Voice program |

### UI v3 feedback (old docs/specs/ui-v3-feedback-1.md: F1 … F7)

| Old label | What it was | Name now |
|---|---|---|
| `F1`, `F2`, `F3`, `F4`, `F5`, `F6`, `F7` | Same letters as Phase 15's steps; in UI v3 comments they meant Export asset, Watermark sizing, Gemini runner, Remove → Removed projects, Library deletion, Jobs history and the last feedback item | Removed projects, Brand Kit, Jobs (by context) |

## Old documents

Where the content of the removed or merged documents lives now (the old files stay in git history).

| Old document | Now |
|---|---|
| `docs/PLAN.md` (the phase plan), `docs/specs/v1-final-plan.md` | [PLAN.md](PLAN.md), [DECISIONS.md](DECISIONS.md) |
| `DECISIONS.md` (root) | [DECISIONS.md](DECISIONS.md) |
| `docs/PHONE-QA.md` | [V1-QA.md](V1-QA.md), "Earlier checks" |
| `docs/UI-LANGUAGE.md`, `docs/specs/ui-v3.md`, the old `docs/DESIGN.md` | [DESIGN.md](DESIGN.md) |
| `docs/specs/project-format.md`, `ai-providers.md`, `render-graph.md`, `docs/render-package.md` | [ARCHITECTURE.md](ARCHITECTURE.md) |
| `docs/specs/recap.md`, `studio-v2.md` | [specs/movie-recap.md](specs/movie-recap.md) |
| `docs/specs/flow-handoff.md`, `prompt-compiler.md`, `workflow-and-approval.md` | [specs/music-video.md](specs/music-video.md) |
| `docs/specs/quick-tools.md` | [specs/subtitles.md](specs/subtitles.md), [specs/voice-audio.md](specs/voice-audio.md) |
| `docs/specs/next-level.md` | [specs/burmese-quality.md](specs/burmese-quality.md); Watch the video in [specs/movie-recap.md](specs/movie-recap.md); Speakers in [specs/dubbing.md](specs/dubbing.md) |
| `spikes/` | [TESTING.md](TESTING.md), "Early spike results" |
| Bootstrap and handoff prompts (`docs/prompts/00`–`05` and the continuation notes), UI feedback notes, old mockups and screenshots | removed; the icon sources moved to `tools/icons/` |

## Tokens that look like labels but are not

These stay in code and docs; they are names from tools, formats or test data, not plan labels.

| Token | What it is |
|---|---|
| `L1` … `L11` | Codes of the Burmese text lint rules (`BurmeseLint`) |
| `S1`, `S2` … | Speaker ids that Find speakers gives to voices in a video |
| `R8` | Android's code shrinker |
| `F0` | Voice pitch (fundamental frequency) |
| `H1` … `H3` | Markdown heading levels |
| `A0`, `A1`, `B1` … | Block and window ids in test fixtures and bench clips |
| `D0` … | Row ids in test logs |
| `F`, `F4`, `R`, `R4` | Agreement scores of the watch bench (all beats, and beats of importance 4–5) |
| `BS.1770`, `EBU R128` | Loudness standards behind AudioCheck |
| `H.264`, `AAC`, `x264` | Codecs and encoders |
