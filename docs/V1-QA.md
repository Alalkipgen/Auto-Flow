# Auto Flow v1.0.2 — phone and PC QA

The one checklist for a phone + PC session on a release candidate. It ships beside the APK and the
Windows installer. Run it once, on the packages of **one** CI run — not after every pull request.
JVM tests, end-to-end tests, Compose screenshots and emulator runs do not close these rows.

Listening is not a QA row: sound is judged by AudioCheck, read back and the benches
([TESTING.md](TESTING.md)). The rows below are what only a real phone and a real PC can show —
install, speed, memory, touch, files and the device's own players.

## Build record — fill from the release candidate's run

| Field | Value |
| --- | --- |
| Source commit (full SHA) / CI run | from `BUILD.txt` beside the APK |
| Android APK / SHA-256 | `autoflow-1.0.2-<sha7>.apk` (release build) + its `.sha256`; app ID `io.github.alalkipgen.autoflow`, version 1.0.2, signed with the stable key (certificate SHA-256 `d7c3e543c25fa829b31b81cd459febdd10ff1cc67d9b16b32601a1962036f2f0`) |
| Windows EXE / SHA-256 | `AutoFlow-1.0.2-<sha7>-unsigned-setup.exe` + `.sha256` (the `windows-installer` job installs, launches and uninstalls it first) |
| Linux `.deb` / SHA-256 | `autoflow_1.0.2_amd64.deb` + `.sha256` (the `linux-deb` job installs, launches and removes it first) |
| Phone / Android version / RAM / font scale | owner |
| PC / OS / CPU / RAM / VLC version | owner |
| Gemini key / Chatbox key used | owner (which key; never the key itself) |

Rules: install **over** the previous build (never uninstall or clear data — projects must survive the
update); an APK signed with another key is BLOCKED-SIGNING, not a substitute. Use a disposable or
restored test project, never irreplaceable media. Each row is PASS / FAIL / N/A with a note; a FAIL
gets an issue and blocks the release until fixed or the owner accepts it in writing.

## 1. Install and update

| # | Where | Do | Expected | Phone | PC |
|---|---|---|---|---|---|
| 1.1 | Android | Install the APK over the installed build | Updates in place; projects, Library and settings are there; a saved key stays masked; About shows 1.0.2 | | — |
| 1.2 | Windows | Run the EXE (no admin) | SmartScreen may warn (More info → Run anyway); per-user install in `%LOCALAPPDATA%\AutoFlow`, Start menu and desktop shortcut; uninstall keeps `%USERPROFILE%\.autoflow` | — | |
| 1.3 | Linux | `sudo apt install ./autoflow_1.0.2_amd64.deb` | Installs to `/opt/autoflow` with a menu entry; starts; `sudo apt remove autoflow` keeps `~/.autoflow` | — | |
| 1.4 | PC | Play a preview with VLC 3.0.x installed, then without it | With VLC: plays. Without: still frames and Exact Frame work and the screen says VLC is needed | — | |
| 1.5 | All | Settings → Diagnostics → **Check everything** | One report; every row OK or a clear reason (ffmpeg, VLC on a PC, keys, models) | | |

## 2. Home and the Quick tools

| # | Where | Do | Expected | Phone | PC |
|---|---|---|---|---|---|
| 2.1 | Home | Look at the tiles | Only tools that work on this device; the Quick tools heading only with a tile under it | | |
| 2.2 | Home | Quick Subtitles → pick a video | One confirm card, one approval, then it runs by itself to the export draft on the project's own steps | | |
| 2.3 | Home | Quick Dub → pick a video | Same as 2.2 with a voice; the dub draft plays | | |

## 3. On-device models

| # | Where | Do | Expected | Phone | PC |
|---|---|---|---|---|---|
| 3.1 | First on-device use | Accept the download card | Size and licences shown first; progress; a failed download can be retried; files checked by SHA-256 | | |
| 3.2 | Low storage or memory | Try with little free space (optional) | A clear memory or storage message, nothing half-installed | | |
| 3.3 | Speed | Subtitles → Transcribe a 10-min Chinese video on the device | Time and peak memory noted (CI runner: 10 min of sound in 9.9 s, peak 700 MB) | | |
| 3.4 | Speed | Remove voices on a 10-min video | Phone ≤ 10 min; time and memory noted; no crash on a 45-min video | | |
| 3.5 | Speed | Read burned-in Chinese subtitles on a 10-min video | Time and memory noted (CI runner ≈ 48 s per 10 min, ≤ 518 MB) | | |
| 3.6 | Speed | Subtitles → Transcribe a 10-min Burmese video on the device (Nara SAR) | Time and peak memory noted (CI runner: 10 min of sound in 14.1 s, peak 1.4 GB) | | |
| 3.7 | Speed | Voice & Audio → speak 1 min of Burmese with Shoon (Nara Mini) | Time and peak memory noted (CI runner: real-time factor 0.1–0.3, peak 628 MB) | | |
| 3.8 | Speed | Subtitles → Transcribe a 10-min Chinese video with Qwen3-ASR 0.6B | Time and peak memory noted (CI runner: 10 min in 52 s, peak 2.5 GB) | | |
| 3.9 | My voice | On a PC: pick My voice, try Choose a clip with the switch off, then on with a 20 s clip; speak two lines; Remove | Choose a clip stays off until the switch is on; the clip is kept (its length shown); each take sounds like the clip and reads back; Remove deletes the clip. On Windows this is the first take with the packed program | — | |

## 4. Subtitles

| # | Where | Do | Expected | Phone | PC |
|---|---|---|---|---|---|
| 4.1 | Source card | A Chinese video | **Transcribe** on the device is offered first (free); other languages show Gemini | | |
| 4.2 | Source card | A video with burned-in Chinese subtitles | **Read burned-in subtitles** on the device is offered first; English stays Gemini | | |
| 4.3 | Translate → Export | Burn the Burmese subtitles | 1–2 lines on screen; the export plays in the phone's or PC's own player | | |
| 4.4 | Export → Shorts | Make a Short | Up to five picks of 30 / 45 / 60 s; the Short exports and plays | | |
| 4.5 | Export → Video with subtitles | 9:16, 16:9 and 1:1 videos; Long then Short; Large then custom 3.0 | Long lines use the safe width, Short about two thirds (they differ in 9:16 too); no line leaves the yellow safe area of the preview; the burned video matches the preview (one box, same place) | | |
| 4.6 | Export → Video with subtitles | Top, Middle, nudges ↑ ↓ ← →, drag on the preview, Reset; reopen the project | The captions move by 1 %, never leave the frame; the choice, look and size are still there after a reopen; the video burns them there | | |
| 4.7 | Export → Video with subtitles | Burmese with ကြည့် / ပြည့် / ကန့် words and a number such as ၂၀၂၄ ခုနှစ် | No line starts inside a syllable; the number stays with the next word; with Noto Sans Myanmar on the phone, English words and digits show (no ☐); a line with ♪, 你好 or こんにちは burns and shows them; a line with 😀 burns | | |

## 5. Dubbing

| # | Where | Do | Expected | Phone | PC |
|---|---|---|---|---|---|
| 5.1 | New Dubbing project | Voice → Original sound | **Remove voices** is the default where it runs; Lower · 15 % and Mute still there; an old project keeps its choice | | |
| 5.2 | Voice → Speakers | Find speakers on a two-speaker video | Speaker pills on the Dub script; each speaker its own voice; Check lines lists problems | | |
| 5.3 | Voice | Edge voice + **Elder** tone | The chip shows only with an Edge voice; choosing a Gemini voice clears it | | |
| 5.4 | Library → Voice cards | Save a speaker's voice as a card, apply it in another project | Name, voice, tone and speed come back; the same name replaces the card | | |
| 5.5 | Export | Dub with removed voices, then Shorts | Music and effects kept, no original voices; the Short exports | | |

## 6. Movie Recap

| # | Where | Do | Expected | Phone | PC |
|---|---|---|---|---|---|
| 6.1 | Style → Audio | **Remove the movie's voices** on, movie sound Low | Export runs voice removal first; the recap has the movie's music without its voices | | |
| 6.2 | Watch | Turn Watch on | Off by default; a cost card for this video at 1 fps and 0.5 fps before confirm; never runs by itself | | |
| 6.3 | Shorts ideas / Export → Shorts | Make a Short | Same card as Subtitles and Dubbing | | |

## 7. Voice & Audio

| # | Where | Do | Expected | Phone | PC |
|---|---|---|---|---|---|
| 7.1 | Separate voices and music | Pick a song or video | Two files (voice, music) saved; both open in the device's player | | |
| 7.2 | Clean up sound → Reduce noise | **Speech (RNNoise)** | Offered; the cleaned file saves | | |
| 7.3 | Text → voice | Speak and save wav / m4a | Files save to Music; the m4a is listed as sound, not video | | |

## 8. Earlier checks (optional, any session)

Checks from earlier releases that only a device can show. Run any of them when there is time; they
do not block a release.

| # | Area | Do | Expected |
|---|---|---|---|
| 8.1 | Layout | Home, Projects, Library, Jobs and Back in portrait and landscape at font scale 1.0 / 1.3 / 2.0, English and Burmese | Labels wrap, main actions stay reachable, nothing clipped; Back keeps the route and the project |
| 8.2 | App language | Settings → Language English → Burmese → English without restart | Every screen follows; projects, voices and approvals do not change |
| 8.3 | Voice lock | Change the voice of a voiced recap | The affected takes and the request count are shown; Keep keeps them as Different voice, Re-speak adds new takes |
| 8.4 | Live preview | Play a recap with layers and captions, then Exact Frame and export at the same time | Layers, captions and Looks match within ±2 %; switching projects while playing shows nothing of the old one |
| 8.5 | Style layers | Move, resize and pinch blur, image and text layers on 16:9, 9:16 and 1:1 | The layer follows the finger; Save keeps it, Cancel restores it |
| 8.6 | Scene transcription | Transcribe picked scenes, cancel, then resume | The confirm card shows requests and today's usage; resume sends only the rest; never the whole movie |
| 8.7 | Music Video | Storyboard → prompts → Ref A/B → copy prompt, open Flow, import the video, accept it | Prompts stay English; versions and accepted videos survive a reopen |
| 8.8 | Inbox | Share a video and an image from the gallery into a project; delete one copy by long-press | Each lands in the Inbox; Attach to Shot works; only the chosen copy is deleted |
| 8.9 | Backup and restore | Back up a project, restore it to a new place | Artifacts, approvals and takes survive; an existing project is never overwritten |
| 8.10 | Background jobs | Speak all, then screen off or switch apps; kill the app during a job; switch projects with a job running | The job finishes or pauses truthfully; no duplicate takes; results save only to their own project |
| 8.11 | Removed projects | Remove a project, restart, Restore it; remove it again and Delete permanently | Restore brings it back unopened; Delete permanently asks first |
| 8.12 | Library and Jobs | Long-press a Brand Kit, a preset and a finished job | Only the chosen item is removed; active and paused jobs offer no Delete |
| 8.13 | Subtitles editor | Edit text and times, split, merge, shift times, Undo; Back with unsaved changes | Save keeps the lines after a reopen; Back asks Save · Discard · Keep editing |
| 8.14 | Subtitles preview | Play, tap a line, Use playhead, Play line | The video jumps to the line; the list follows playback |
| 8.15 | Subtitles export | Export `.srt` (Share, Save to Downloads) and Video with subtitles; Check one frame | The `.srt` opens elsewhere; the video keeps the source's size, frame rate and sound; the frame matches the video |
| 8.16 | Transcribe and Translate | Transcribe a spoken video, pause, resume; translate with an added name | Only the remaining parts are sent; names are written as given; hand-edited lines stay |
| 8.17 | Voice & Audio | Text → voice with a long text, lock the phone during Speak; Clean up sound; Video sound | The job goes on in the background; only changed parts are spoken again; files save and play |
| 8.18 | Dubbing | Video → Translate → Dub script → Voice → Style → Export with a render in the background | The notification shows progress; the dubbed video plays in the device's player |
| 8.19 | Render package | Make a render package on the phone and open it on a PC | The project opens and renders the same video |
| 8.20 | Config only | Make a Config only package on the phone; open it on a PC and choose the video (first a different one) | A different video is refused with the size and length it expected; with the right one the project opens and renders the same video |
| 8.21 | Background render | A long render (Android 12+ and a Samsung): screen off and the app in the background throughout; again with notifications turned off and with battery saver on; then swipe the app away mid-render | Progress and Cancel work and the file is saved; with notifications off it still renders; when battery saver or the phone stops it, the job says why and does not start again; after the swipe the job says the app was closed and no part file stays |
| 8.22 | Quick run in the background | Start Quick Dub, then switch apps until Speak ends | The run waits before the dubbed video; the notification names it and opens the project, where Continue goes on |
| 8.23 | Computer render | A long render with the window minimised, the screen locked, then sleep and wake | The render goes on after wake and is saved; it does not end as timed out |
| 8.24 | Multiple Gemini keys | Save two keys from different accounts in Settings → API keys; run Watch the video and a long Translate until the first key answers 429; then save a wrong key as key 3 | Each key's Today count goes up; at key 1's daily limit the work goes on with key 2 (Watch pauses first and says it uploads the video again with key 2, with its size); the wrong key is marked Not accepted and skipped; no key shows in the log or the diagnostic report |
| 8.25 | One API keys row | In Settings → API keys, remove Key 1 while Key 2 stays; then, with no Gemini key, save only the Chatbox AI key | With Key 2 only, the card and row chips stay Saved, Test (it uses Key 2) and Test TTS work, and the next Add key fills Key 1; with the Chatbox AI key only, the API keys row says Saved and the Gemini API keys card Not saved |

## 9. Sign-off

| Field | Value |
| --- | --- |
| Rows FAIL (issue links) | |
| Rows N/A and why | |
| Owner's go (date, words) | |

After the go: `.github/release-tag.txt`, the GitHub Release with the three packages, then the freeze
([RELEASE.md](RELEASE.md)).
