# Changelog

## v1.0.2

- **Long dubs export**: a dub with thousands of lines could not export on Android, Linux or Windows, because the sound-ducking filter grew past the longest command ffmpeg can be started with; a long filter graph now goes to a file that ffmpeg reads, and the ducking picks each voice span by time, so a two-hour dub mixes about as fast per minute as a short one.
- **Dub voice in windows**: the voice track was mixed as stems of the whole video's length, so a long dub needed hundreds of gigabytes, a single WAV stopped at 4 GiB, and parts of earlier lines were never deleted; the voice is now made in windows of about 10 minutes cut where no line sounds and read in order by the export, an edited line makes only its window again, stems and unused parts are deleted, and Export prepares a long dub without freezing the screen.
- **Import song, Voice Split and song playback details**: an error or a closed screen while a song was imported left Import song ignoring taps until the screen was opened again; it now always ends the import and says why. Separating a file whose music and voices are already there no longer adds a Jobs row or shows an Android notification. The song player on Android ignores a volume or speed that is not a number, as the movie player does, and a Snap to beat summary is not shown for a storyboard without shots.
- **Storyboard and Library messages in Burmese**: a Storyboard refusal (wait for the running job, a shot without a scene, a version no longer in the project, a failed save) and a voice card or pronunciation suggestion that a damaged Library could not take were shown in English in the Burmese UI; they now follow the UI language, and a damaged Library says how to fix it.
- **Inbox attach of a large video**: while a file was copied to a shot nothing showed it and taps on Attach to shot were ignored, and leaving the Inbox during the copy kept the copy but never attached it, so the file stayed in the Inbox; the Inbox now says which file is being attached, Attach to shot waits, and a copy once started is always attached.
- **Settings, projects and Flow details**: a Check everything row or the Chatbox AI model list whose request breaks now says why instead of closing the check; Home warns when Transcribe goes to a service without a key; Delete permanently says the render check failed instead of "busy"; the diagnostic report never shows a job's done count below zero; a Settings page saved by an older version opens the main page; a video imported to a Flow shot keeps a change made to the project while the file was read, and goes nowhere when another project was opened meanwhile; a render package with only lines or only line length keeps the other; a batch sheet's Copy prompt copies its own row; a take's ▶ that starts slowly is no longer stopped at once; the Suggest timings confirm no longer comes back by itself after another job; an AI job asked for while the computer app closes runs at the next start; and the Android video preview is 16:9 before its first frame.
- **AI jobs, renders and checks that stop cleanly**: an OCR, Translate, Watch or Find speakers job that was cleared from the job list once it finished now opens its result instead of waiting forever, and a voice job cleared the same way no longer says it was cancelled; two quick taps on Video with subtitles queue one video; a render cancelled just as ffmpeg sent progress stays cancelled; a stopped ✨ Fix flagged lines can be asked again and a damaged finding no longer breaks it; a Movie Recap block's ▶ no longer plays the next block's take when you move on; a damaged speech model gives no speech share instead of an error; a checked frame that cannot be shown says so; and Translate with only your edited lines left says to turn on "Also replace my edits" instead of offering 0 lines.
- **Large text fits**: at the largest font a clip's time range in a Movie Recap block was cut with "…" and the Model config JSON broke a key mid-word; both now wrap after a dash or a bracket. The Movie Recap mini bar no longer squeezes in under the full-screen timeline.
- **Recap, Dubbing and Flow details**: a replaced movie of the same size no longer shows the old movie's scene frames; Scene transcription and Shorts read only the subtitles file the import wrote; one damaged row in `projects.json` no longer empties the project list; Dubbing's No voice filter skips lines with nothing to say; approving a reference that cannot be saved says why; a Flow card's typed credits stay with their project; the folder box shows a folder name without a trailing `/`; a Chatbox effort saved as `High` shows High.
- **More screens in Burmese**: the shot badge and button "✓ Prompt", the Movie Recap titles and the thumbnail's "frame at" time were English in the Burmese UI; a test now finds English-only text on the shared screens.
- **Backup sizes in GB**: a backup above 1000 MB read as `5120 MB`; it now reads `5.1 GB`.
- **Diagnostic report hides more secrets**: `secret=`, `password=`, `access_token=` and `Bearer` values in a job error are masked like keys.
- **Damaged project values stay usable**: a blur box or layer saved with too few numbers (a hand-edited or damaged `project.json`) closed the editor on Move or Resize; it now opens as a box you can move. Suggested lyric times past the song end no longer end before they start, `hero girl` and `HERO_GIRL` are flagged as the same character, a speaker is never numbered past 999, a short Watch Mode part still gets 1-second beats, a job cancelled just as it finished keeps its list, and an old project with a replicated voice is no longer read as recorded.
- **All shots stays as you left it**: closing or opening All shots on the Shot sheet was undone when the window was resized or the phone turned across the wide layout.
- **Saved lyric timings stay in their project**: saving lyric timings while another project opened could write the timings file into that other project's folder.
- **A damaged Library is never wiped**: when `library.json` could not be read, the Library showed empty and the next save (a Brand Kit, a voice card, a pronunciation fix, opening a render package) replaced everything in it. Now nothing is saved to it; the Library screen says so and offers Restore the last good copy (each save keeps `library.json.bak`) or Start a new Library, and either keeps the damaged file as `library.json.damaged-<time>`.
- **Files stay in their folders**: a damaged or hand-edited `library.json`, render meta file or AI job could name a file outside Auto Flow's folders (`../`, a full path), and Auto Flow read or copied it; a Library file must now be `files/<name>`, a saved render must be its own file and an AI job id must be a plain id, else it is shown as damaged or missing.
- **Damaged numbers no longer stop a render**: a border colour that is not `#RRGGBB`, a volume or loudness target that is not a number, a speed of infinity (it hung the render) or a time below zero is now written as a value ffmpeg takes; a huge gap between voice parts no longer breaks Save, two Watch Mode copies of the same movie are no longer made into one file at once, and the voice-removal speech scan needs half the memory on long movies.
- **Recap background picture after a move**: a background picture was saved as a full path, so the preview could not show it and the render lost it once the project folder moved; it is now saved as `library/<name>`, and an older project's full path into its own `library/` is put right when it opens.
- **Recap caption timing**: the timing fields showed `0:60.0` near a full minute and, on a phone set to Burmese or another language that writes 1,5, could not be read back; a typed `0:32.3` was saved as 32.299 s and Save without a change moved the time. The fields now read the same in every language, accept a comma and Burmese digits, keep typed tenths exactly, and keep the exact time of a field left as it was.
- **Times below zero**: a clip start or a timing slightly before zero read as `0.-500` or `0:0-1`; it now keeps its sign (`-0.500`).
- **ffmpeg never gets a broken number**: a pause length, fade or cue time below zero was written as `0.-500`, a cue gain that was not a number as `volume=NaNdB`, and a voice card speed outside 0.5–2 went into one `atempo`; each now stays a value ffmpeg takes.
- **Subtitles and media details**: a subtitle version whose project save failed is removed instead of left unused; a video whose tracks could not be read is read again when Subtitles opens; a renamed ffmpeg is never probed as ffprobe; a read-back not found yet is looked up again; download sizes under 1 MB read in KB (not `0 MB`) and just under 1 GB read `1.0 GB` (not `1000 MB`); frame rates, line lengths and timing labels round instead of cutting off; a job with no parts yet says Starting, Paused or Stopped instead of "0 of 0"; a finished render stops being watched.
- **Recap scenes pages**: unpicking scenes while "picked only" was on could leave the list on a page past the end, empty; it now stays on the last page.
- **Custom caption colour and size**: a mistyped colour cleared the colour already chosen, and a size such as `1,5` or `NaN` was dropped or could break the save; a wrong value now changes nothing and says why, a comma works, and a size outside 0.5–3 says which value was used.
- **Smart Fit speed and slow motion on any system language**: on a phone or computer set to Burmese (or a language that writes 1,5), a render that sped up a voice or slowed a clip failed; ffmpeg now always gets 1.5.
- **Background image without a picture**: choosing Background image before picking a picture closed the app; the preview now shows black bars, as the render does, until a picture is chosen.
- **Odd inputs get a plain answer**: a currency of more than one letter added to the speech settings (for example `Ks`) is read out when written against the number (`5000Ks`), `.m4b` and other alias extensions count as sound or video, and voice removal that cannot read or write its work files now says so instead of stopping the job with an unexplained error. Out-of-order speech stretches, very wide OCR crops and a hand-edited sound floor at 0 dB no longer break the helpers that read them.
- **Android notifications and shares**: the Quick run notification of one project could open another whose folder name had the same hash, two files shared at once under the same name could leave only one in the Inbox, and a share that also asked to open a project opened nothing; each now does what it says. A Self-test frame that cannot be saved no longer ends the Self-test, an AI job queued without its id no longer fails the jobs after it, and a Transcribe or Quick run job removed from the Jobs list as it finished is no longer reported as cancelled or stopped.
- **Crash report on Android**: when the app could not start its parts, it closed again at every launch without showing why; it now shows the saved report and Self-test.
- **Large files on Android**: picking a big movie froze the app while it was copied (and could show "isn't responding"); the copy now runs in the background.
- **Inbox Attach without freezing**: attaching a video from the Inbox to a shot read the whole file into memory on the main thread, so a big video froze the app (and could close it on a phone); it is now copied a part at a time in the background, and a change made to the project meanwhile is kept.
- **AI jobs in the background on Android**: when Android refused to start the next queued AI job in the background, it stayed "Queued" forever; it now pauses with the reason and Resume continues it.
- **Downloaded model config stays usable**: a `config/models.json` whose Watch wait was shorter than one check gave up before looking, cost rates below zero or out of order showed a range below zero, an Edge setup without its origin, user agent or format offered voices that Edge then refused, and voices listed as `my-MM` were not found for Burmese; each now works or is not offered. A movie copy deleted before its Watch upload ends the run with a message instead of an error, and a speaker made up in a refused Find speakers answer is no longer kept.
- **Delete permanently waits for renders on the computer**: a project could be deleted while its render was still writing on Windows and Linux; it is now refused as busy, as on Android.
- **Library, Jobs and Inbox say what happened**: applying a Brand Kit whose watermark file could not be copied no longer points the project at a missing file, and a kit without a watermark keeps the project's own; a caption preset with an unknown size says it cannot be used instead of applying size M. Every Jobs card says its error in the app's words (not only Speak), each media task has its own buttons, and Open on a job whose folder now holds another project says so instead of opening it. An Inbox file attached to its shot that could not be moved out of the Inbox says so.
- **Closing the computer app stops its work**: closing Auto Flow during a render left ffmpeg running in the background; closing now stops the render (and removes its unfinished file) and stops AI jobs, which go on the next time the app opens.
- **Lighter preview on Android**: the paused Movie Recap preview kept copying the same picture 25 times a second; it now copies only new pictures, so the phone stays cooler.
- **Android numbers and notifications**: the render speed, the self-test sizes, frame rates and report time use plain 0–9 digits on a phone in any language; tapping the AI job notification opens the app also after its text changed; the self-test battery line says when the level is unknown and shows a cold battery as −0.5 °C, not 0.-5 °C; a self-test render that was cancelled shows as skipped, not failed.
- **Tiny widths**: a segmented choice or the subtitle cue strip squeezed to almost nothing (while a panel opens) could close the app; they now just draw nothing.
- **Make package right after a failure**: tapping Make package again just after a package failed could do nothing, and a run that was ending could clear the next run's busy state.
- **Synced lyrics past the song end**: Music Video storyboard could stop with an error when a synced line started after the song's end; such a line no longer moves a section.
- **Voice and project errors in Burmese**: changing the Movie Recap voice, a TTS that is off, busy or gives unreadable audio, the free-tier limit, and a project that cannot be opened, updated or recovered from its backup now say so in the UI language; the suggested Brand Kit and caption preset names are translated too. Unused rights texts were removed.
- **Storyboard edits kept while the AI writes**: an AI storyboard action saved the project as it was when the request started, or threw away its whole answer when anything had changed meanwhile; it now writes into the project as it is when the answer comes, so a shot you edited keeps your edit (and says so), other shots get the AI's work, and settings or approvals changed meanwhile stay. A whole new storyboard is still not saved over shots changed meanwhile. The "Keep my Burmese scene" switch no longer resets while another job runs, and your idea or style text can contain the words "STYLE" or "LANGUAGE" without them being replaced in the prompt.
- **Voice recording on the computer**: a recording that could not be written (disk full, no permission) was shown as saved; it now says so.
- **Tools end cleanly**: a tool that read its input waited until its timeout, a tool's pipes stayed open after it ended, and a very long timeout ended a run at once; all three are fixed.
- **Cancel during measuring**: a cancel during the loudness measurement or the Edge voice decode was read as a failure; it now stops the work as a cancel.
- **On-device model download**: a half-downloaded model the server would not resume kept failing with HTTP 416; the next try now starts it again.
- **Closing and saving that never step on each other**: a new on-device model list no longer frees the speech or OCR engine while it still reads (the read ends first, and closing never waits for it); two API keys saved at the same moment both stay, also from two open apps; on Windows a project folder written in other capitals shares its lock; the computer's movie preview finds VLC without freezing the window and stops asking a player that failed; closing the app waits at most 10 s for an AI job; a damaged AI job asked for again runs once, not twice; screens no longer read the model files on every frame; the voice separation library is checked byte for byte; the Android self-test escapes its subtitle path.
- **Recap caption fit**: Movie Recap's captions get the Lines (1 / 2) and Length (Short / Long) chips of Subtitles, Dubbing and Music Video, and a caption preset keeps the choice. Hand-tuned chunk times of a block go back to automatic when its number of chunks changes (another fit, size or text).
- **Caption Fit**: every tool (Movie Recap, Quick Recap, Dubbing, Quick Dub, Subtitles, Quick Subtitles, Music Video, Shorts, the Recap chunk editor and the Music Video cards) breaks caption lines by their measured width in the caption font — the font's own letter widths, the same on the phone, the PC and `--render` — instead of a character count. Long uses the frame's whole safe width and Short about two thirds, so they differ in 9:16 too; the box padding and the outline are counted, and bottom captions keep clear of a bottom logo. A large custom size never runs past the safe area. Defaults: 9:16 and 1:1 two Long lines, 16:9 one Short line. Medium in 9:16 Dubbing, Subtitles and Shorts is 1/18 of the width (60 px at 1080 × 1920, as Movie Recap).
- **Caption line breaks**: never inside a syllable with a dot below (ကြည့်, ပြည့်, ကန့်, မြင့်), numbers stay with the next word, two lines are balanced, each part shows at least `subtitles.minCueMs`; Subtitles' "Both" shows the original and the Burmese stacked, as Music Video.
- **Caption Place**: Bottom / Middle / Top, nudges of 1 %, Reset and dragging on the preview in Movie Recap, Dubbing, Subtitles and Music Video (Shorts use the source tool's), saved in the project, caption presets and Brand Kits. The whole caption stays inside the frame, 9:16 captions sit on the safe area's 20 % (not 8 %), and lines are spaced by the font's real height (Music Video's karaoke lines no longer overlap).
- **Preview = render**: the export draws one see-through box under the caption, with the preview's padding, and an outline as thin as the preview's; Recap and Music Video outlines scale with the output size; Subtitles' preview uses the caption's place across too.
- **Captions on Android without ☐**: Noto Sans Myanmar has no Latin letters or digits — they are drawn in Pyidaungsu, installed beside it; a character neither has (♪, Chinese, Japanese) is drawn from a font that has it — a Settings or built-in font, else the phone's own — copied beside them, and the burn is never stopped for it. Emoji need an emoji font with outlines in Settings (such as Noto Emoji): the phone's are colour pictures libass cannot draw.
- **Subtitles look saved**: the burn's look, size, lines and length (Subtitles, Quick Subtitles) and Dubbing's lines and length are saved in the project; Subtitles uses Dubbing's caption style card.
- **Subtitle edits are never lost**: in the edit panel, a time that is not a time no longer lets Done, Previous, Next, Split, Merge or Add go on (which dropped the typed text); the panel stays on the line until the time is fixed. − / + and Use playhead start from the typed time instead of the saved one. With "Only lines with warnings" on, ↑ / ↓ move through the lines shown and "To check" on a hidden line shows it instead of jumping to the first row. An audio check that could not run yet (no ffmpeg yet, or it failed) is tried again later instead of never for the session.
- **Config only**: the Render package card makes a package without the big videos (it says it is not a backup); Open package asks for them and checks each by size and length, and `AutoFlow --render` takes them with `--source`.
- **Model config check**: a downloaded `config/models.json` must keep the Chatbox AI address on `ai.chatboxai.app` and the Edge voices on `speech.platform.bing.com` (the license key and the Edge token go there), and the price note names the models it prices.
- **Check everything with every Gemini key**: Check everything asks each saved Gemini key (1–5) once, one row each ("Key 2 · …"), instead of only key 1, so a later key alone is no longer "No key saved". The diagnostic report lists which keys are saved ("Gemini keys: set · saved: 2, 4").
- **Check everything checks the voice and Chatbox AI Transcribe**: with a Gemini key saved, Check everything also speaks one short line with the Gemini voice ("Gemini voice" row); with Transcribe set to Chatbox AI and a Transcribe model other than the text model, it sends one second of silence to it ("Chatbox AI Transcribe" row). The Chatbox AI key row now says Look when the picked model did not answer and the next one did, as the Gemini row does.
- **Skipped voice lines are counted**: a Dub or text-to-voice Speak whose lines changed (or whose script was no longer approved) after Start said every line was spoken; it now says how many were spoken and how many were skipped, and the Jobs row counts the saved clips. Find speakers says when the video is missing or no project is open, and when it ended without answers; a voice card saved for a speaker that could not switch to it says so; a speaker search whose saved part cannot be read fails instead of ending with nothing; a joined voice made while a part changed is not used; a dub preview that failed has Retry; ↑ / ↓ on a long dub list keep the chosen line in view.
- **No internet**: an AI job that loses the connection pauses and says to reconnect, then Resume; a request that never left the device is asked again by itself first. A request that takes over 180 s (was 120 s) also pauses instead of asking the next model, so the same work is not paid twice.
- **Chatbox AI**: Settings → AI & keys says, behind the Chatbox AI card's ⓘ, that Chatbox AI answers only text and Transcribe, and that burned-in subtitles read by AI, Watch and Gemini voices always use the Gemini key; the Transcribe note moved there too. A warning line shows only while Chatbox AI is chosen and no Gemini key is saved.
- **One API keys row in Settings**: the Gemini and Chatbox AI keys open from one "API keys" row, and all five Gemini keys sit in one card with one field. With only a later key saved (key 1 removed), Settings no longer says "Not saved", and Test uses that key.
- **Who answered**: a busy pause or an error from Transcribe, Translate, the speaker pass, Check lines or Sync lyrics names the service that answered (Chatbox AI or Gemini), and a Chatbox AI error no longer reads "Gemini: Chatbox AI: …". Buttons and confirm cards name the service Settings picks too: Write script, Translate to Burmese, Shorten, the Transcribe and Translate request counts, "… is writing the script", the Watch plan and the locked Input note (for example "Write script (Chatbox AI)").
- **Quick tool tiles**: on Home, Quick Subtitles and Quick Dub are the Subtitles (blue) and Dubbing (amber) tiles with one shared Lightning badge in the corner, instead of two plain buttons.
- **Text clean-up**: the newest screens say less: the Source card has no later-update tile when the film has sound, and the read-the-picture result says that signs and titles can come in; how voice speed and speaker voices work, how Shorts ideas and Shorts (9:16) pick their clips, what the Watch test run found for the two speeds, what Watch Mode changes in a quick recap, and which on-device models are downloaded with their licences now sit behind an ⓘ; the Watch confirm drops its repeat of the upload notice. Empty states, errors, costs and warnings stay.
- **Android text in the app's language**: the crash screen, the Copied and cannot-share messages, the notifications of AI jobs, renders, the Self-test and Quick runs, and their channel names in Android's settings follow the language chosen in Settings (they were English only); an AI job's notification names the job as the Jobs screen does. A test keeps English-only text out of those calls.
- **Chatbox AI errors**: a request too long for the model says so instead of trying every model, a per-minute limit is waited for instead of being read as used-up points, an error that only names "model" no longer skips to the next model, and a model Chatbox AI does not offer no longer moves the Gemini model of the same name last.
- **Cost before every AI run**: Write script, Translate, Speak (Voice & Audio, Dubbing, Speak all and one block with a Gemini voice), Shorten, Generate storyboard, Regenerate all, a new take, Rewrite affected shots and Suggest timings now show ≈ tokens and requests on their confirm, from the prompts they would send and the rates in `config/models.json`; Edge voices and Manual AI show none.
- **Renders in the background**: when Android stopped a render (6 hours a day in the background, battery saver, the phone's app sleep) it started the whole render again; it now ends and says why, and a render cut off by closing the app says so and leaves no unfinished file. The foreground check looks again on phones that report late, a computer that slept no longer ends a render as timed out, and Quick Subtitles and Quick Dub wait before their next step while the app is in the background, with a notification that opens the project.
- **A render stays with its project**: leaving the Export screen's project during a render and coming back showed no progress or Cancel and let Render start the same video again; each project now keeps its own run. A Movie Recap whose movie voices were still being removed when another project was opened, or started a render, never made its video; it now starts when the removal is done.
- **Multiple Gemini keys**: Settings → AI & keys holds up to five Gemini keys, used in order. A key at its daily limit hands the work to the next one, a per-minute limit waits on the same key, a key Google refuses is marked and skipped, and each key's requests today are shown. Watch uploads the video again for another key, and when every key is at its daily limit the job pauses until midnight Pacific with Resume.
- **Gemini keys**: a key Google answers with 403 (allowed, but not for this work) hands the work to the next key instead of stopping the job, and the daily limits reset at midnight Pacific in summer too (daylight saving time was ignored, so the reset and the usage day were an hour late from March to November).
- **Sharing from the phone's own storage**: on a phone that keeps projects in the app's internal folder (no external app folder), Open and Share of an export failed; both folders can now be shared.
- **Busy states that always end**: an on-device model download that hit a storage error, a stopped Check one frame, and a backup or restore that hit an unexpected error could stay busy for good; they now end and say why.
- **Buttons come back after a failure or a stop**: Make package, choosing a Config only package's videos, Dubbing Export, Shorten, ✨ Check lines, Clean up sound, Music Video Translate, ✨ Suggest pronunciations and Save to Downloads of a subtitle file could stay busy for good when their work was stopped or failed part way (a full disk, a video whose size could not be read, a queue that refused the step); each now gives its button back and says why. Clean up sound's "cannot make audio files here" is now in Burmese too. A Config only package of a Music Video whose accepted video was another shot's version did not ask for it back; it does now. Suggestions the Library could not save are no longer shown as added, and Music Video translations that could not be saved are no longer counted.
- **Android robustness**: two quick taps on a file pick or on Record no longer lose the first pick or open the microphone twice; a backup or saved file that Android did not finish publishing is reported instead of shown as saved; Share report with no app to receive it says so; Self-test runs the Media3 fallback when ffmpeg cannot list its filters or encoders.
- **New app icon**: Auto Flow now shows the owner's logo as its icon: the Android launcher (also as a themed icon), the Windows installer, Start menu and taskbar, the Linux menu and the window's title bar.
- **Write script after a timeout**: a script part that got no answer in 180 s was asked again at once in two halves, so a request that may already be billed was paid again; the run now stops with the finished scenes kept and says so, and the next ✨ Write script asks that part in halves (smaller again after another timeout).
- **A Gemini model that does not take a setting**: when a model answered 400 because it does not take a thinking or media resolution setting, the job stopped; the next model in the list now does the work (the refused request is not billed). Any other 400 still stops the job.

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
- **Tools on by default**: `tools.subtitles`, `tools.voiceAudio` and `labs.dubbing` are now on in `config/features.json`, so the Home tiles Subtitles, Voice & Audio and Dubbing open on a fresh install (they showed "Planned" before). Self-test → Preview features can still turn them off. (Later in v1.0.0 the last flags, `config/features.json` and Preview features were removed: every built tool is always on.)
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
