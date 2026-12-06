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

## 4. Subtitles

| # | Where | Do | Expected | Phone | PC |
|---|---|---|---|---|---|
| 4.1 | Source card | A Chinese video | **Transcribe** on the device is offered first (free); other languages show Gemini | | |
| 4.2 | Source card | A video with burned-in Chinese subtitles | **Read burned-in subtitles** on the device is offered first; English stays Gemini | | |
| 4.3 | Translate → Export | Burn the Burmese subtitles | 1–2 lines on screen; the export plays in the phone's or PC's own player | | |
| 4.4 | Export → Shorts | Make a Short | Up to five picks of 30 / 45 / 60 s; the Short exports and plays | | |
| 4.5 | Export → Video with subtitles | 9:16 video, Long, then Short; Large | Lines fill the width inside the safe sides (Long) or about two thirds (Short); the text sits above the bottom 20 %; the preview's lines and boxes match the video | | |
| 4.6 | Export → Video with subtitles | Original or Both with Chinese and ♪ lines | Phone: no boxes (☐) in the video, or the burn stops naming the letters; Both shows original and Burmese together | | |
| 4.7 | Export | Pick Boxed / Large / 2 lines, close and reopen the project | The choices are still there | | |
| 4.8 | Export → Video with subtitles | Caption style: yellow, XL, outline 8; Position Top, then ← ↑ twice, then Move on the preview and drag | The preview and the burned video show the same style and place; the caption never leaves the frame; Reset puts it back | | |
| 4.9 | Export → Shorts | Position Middle on the Shorts card | The Short's captions are in the middle; the Subtitles video keeps its own place | | |

## 5. Dubbing

| # | Where | Do | Expected | Phone | PC |
|---|---|---|---|---|---|
| 5.1 | New Dubbing project | Voice → Original sound | **Remove voices** is the default where it runs; Lower · 15 % and Mute still there; an old project keeps its choice | | |
| 5.2 | Voice → Speakers | Find speakers on a two-speaker video | Speaker pills on the Dub script; each speaker its own voice; Check lines lists problems | | |
| 5.3 | Voice | Edge voice + **Elder** tone | The chip shows only with an Edge voice; choosing a Gemini voice clears it | | |
| 5.4 | Library → Voice cards | Save a speaker's voice as a card, apply it in another project | Name, voice, tone and speed come back; the same name replaces the card | | |
| 5.5 | Export | Dub with removed voices, then Shorts | Music and effects kept, no original voices; the Short exports | | |
| 5.6 | Style → Captions | 9:16 dub, custom size 3.0, watermark bottom right | Every line inside the frame and clear of the logo; lines and length kept after reopening | | |
| 5.7 | Style → Captions → Position | Middle, nudge →, then drag on the preview; save as a Brand Kit and apply it in another dub | The export burns the captions where the preview shows them; the kit brings the place too | | |

## 6. Movie Recap

| # | Where | Do | Expected | Phone | PC |
|---|---|---|---|---|---|
| 6.1 | Style → Audio | **Remove the movie's voices** on, movie sound Low | Export runs voice removal first; the recap has the movie's music without its voices | | |
| 6.2 | Watch | Turn Watch on | Off by default; a cost card for this video at 1 fps and 0.5 fps before confirm; never runs by itself | | |
| 6.3 | Shorts ideas / Export → Shorts | Make a Short | Same card as Subtitles and Dubbing | | |
| 6.4 | Style → Captions | 9:16 and 16:9 recaps, Small → XL → custom 3.0, box on | 9:16 two Long lines, 16:9 one Short line by default; lines shorten as the size grows and never leave the frame; Exact frame = the preview | | |
| 6.5 | Style → Captions | Burmese with ကြည့် / ကန့် / မြင့် and "3 ခု" | No line starts with ည့် / န့် / င့်, none ends with a number; two lines are about the same width | | |
| 6.6 | Music Video → Preview | Karaoke with synced lines, 9:16 and 16:9 | The sung and next lines never overlap; the title card fits | | |
| 6.7 | Style → Captions → Position | Top, then a caption preset saved and applied in another recap | The captions sit at the top in the preview, Exact frame and the export; the preset brings the place | | |
| 6.8 | Music Video → Style & Preview | Lyrics Top, nudge ↓, drag on the preview | The lyrics move, the title card does not; the export matches the preview | | |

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
| 8.24 | Multiple Gemini keys | Save two keys from different accounts in Settings → AI & keys; run Watch the video and a long Translate until the first key answers 429; then save a wrong key as key 3 | Each key's Today count goes up; at key 1's daily limit the work goes on with key 2 (Watch pauses first and says it uploads the video again with key 2, with its size); the wrong key is marked Not accepted and skipped; no key shows in the log or the diagnostic report |

## 9. Sign-off

| Field | Value |
| --- | --- |
| Rows FAIL (issue links) | |
| Rows N/A and why | |
| Owner's go (date, words) | |

After the go: `.github/release-tag.txt`, the GitHub Release with the three packages, then the freeze
([RELEASE.md](RELEASE.md)).
