# v1.0.0 — one phone + PC QA session (Phase 15 F7)

Spec ([v1-final-plan](specs/v1-final-plan.md) §6 F7): "one phone + PC QA session" before the owner's go. This page is
the checklist for that one session: every row Phase 15 left **PHONE_PENDING** (PLAN F3–F5) and the install of the three
v1.0.0 packages. Run it once, on the artifacts of **one** CI run of the release candidate — not after every PR. JVM
tests, the end-to-end tests (F6), Compose screenshots and emulator runs do **not** close these rows.

Listening is not a QA row (D-136): the sound is judged by AudioCheck, read-back and the benches. The rows below are what
only a real phone and a real PC can show — install, speed, memory, touch, files and the device's own players.

## Build record — fill from the release candidate's run

| Field | Value |
| --- | --- |
| Source commit (full SHA) / CI run | from `BUILD.txt` beside the APK |
| Android APK / SHA-256 | `autoflow-1.0.0-<sha7>.apk` (the release build, D-230) + its `.sha256`; app ID `io.github.alalkipgen.autoflow`, version 1.0.0, signed with the stable key (certificate SHA-256 `d7c3e543c25fa829b31b81cd459febdd10ff1cc67d9b16b32601a1962036f2f0`) |
| Windows EXE / SHA-256 | `AutoFlow-1.0.0-<sha7>-unsigned-setup.exe` + `.sha256` (from the `windows-installer` job, which installs, launches and uninstalls it first) |
| Linux `.deb` / SHA-256 | `autoflow_1.0.0_amd64.deb` + `.sha256` (from the `linux-deb` job, which installs, launches and removes it first) |
| Phone / Android version / RAM / font scale | owner |
| PC / OS / CPU / RAM / VLC version | owner |
| Gemini key / Chatbox key used | owner (which key; never the key itself) |

Rules: install **over** the previous build (never uninstall or clear data — projects must survive the update); a
debug-key or runner-key APK is BLOCKED-SIGNING, not a substitute. Each row is PASS / FAIL / N/A with a note; a FAIL
gets an issue and blocks the go until fixed or the owner accepts it in writing.

## 1. Install and update

| # | Where | Do | Expected | Phone | PC |
|---|---|---|---|---|---|
| I-1 | Android | Install the APK over the installed build | Updates in place; existing projects, Library and settings are there; About shows 1.0.0 | | — |
| I-2 | Windows | Run the EXE (no admin) | Per-user install in `%LOCALAPPDATA%\AutoFlow`, Start menu + desktop shortcut; About shows 1.0.0; uninstall keeps `%USERPROFILE%\.autoflow` | — | |
| I-3 | Linux | `sudo apt install ./autoflow_1.0.0_amd64.deb` | Installs to `/opt/autoflow`, a menu entry "AutoFlow"; starts; `sudo apt remove autoflow` keeps `~/.autoflow` | — | |
| I-4 | PC | Play a preview with VLC 3.0.x installed, then without it | With VLC: plays. Without: still frames / Exact frame work and the screen says VLC is needed for playback | — | |
| I-5 | All | Settings → Diagnostics → **Check everything** | One report; every row OK or a clear reason (ffmpeg, VLC on a PC, keys, models) | | |

## 2. Home (U-7, U-5)

| # | Where | Do | Expected | Phone | PC |
|---|---|---|---|---|---|
| H-1 | Home | Look at the tiles | Only tools that work on this device; no **Planned** tile; Quick tools heading only with a tile under it | | |
| H-2 | Home | Quick Subtitles → pick a video | One confirm card, one approval, then it runs by itself to the export draft on the project's own steps | | |
| H-3 | Home | Quick Dub → pick a video | Same as H-2 with a voice; the dub draft plays | | |

## 3. On-device models (F3, F4, U-6a)

| # | Where | Do | Expected | Phone | PC |
|---|---|---|---|---|---|
| M-1 | First on-device use | Accept the download card | Size and licences shown before download; progress; a failed download can be retried; the files are checked (SHA-256) | | |
| M-2 | Low storage / memory | Try with little free space (optional) | A clear LowMemory / storage message, nothing half-installed | | |
| M-3 | Speed (G-ASR) | Subtitles → Transcribe a 10-min Chinese video on the device | Time and peak memory noted here (runner: 10 min of sound in 9.9 s, peak RSS 700 MB) | | |
| M-4 | Speed (G-SEP, U-6a) | Remove voices on a 10-min video | Phone ≤ 10 min (G-SEP criterion); time and memory noted; no crash on a 45-min video | | |
| M-5 | Speed (G-OCR) | Read burned-in Chinese subtitles on a 10-min video | Time and memory noted (runner ≈ 48 s per 10 min, ≤ 518 MB) | | |

## 4. Subtitles (U-1, U-4)

| # | Where | Do | Expected | Phone | PC |
|---|---|---|---|---|---|
| S-1 | Source card | A Chinese video | **Transcribe** on the device is offered first (free); other languages show Gemini | | |
| S-2 | Source card | A video with burned-in Chinese subtitles | **Read burned-in subtitles** on the device is offered first; English stays Gemini | | |
| S-3 | Translate → Export | Burn the Burmese subtitles | 1–2 lines on screen; the export plays in the phone's / PC's own player | | |
| S-4 | Export → Shorts | Make a Short | Up to five picks of 30 / 45 / 60 s; the Short exports and plays | | |

## 5. Dubbing (U-6c, U-6f, U-6g, U-2, U-4)

| # | Where | Do | Expected | Phone | PC |
|---|---|---|---|---|---|
| D-1 | New Dubbing project | Voice → Original sound | **Remove voices** is the default where it runs; Lower · 15 % / Mute still there; an old project keeps its mode | | |
| D-2 | Voice → Speakers | Find speakers on a two-speaker video | Speaker pills on the Dub script; each speaker its own voice; Check lines lists problems | | |
| D-3 | Voice | Edge voice + **Elder** tone | The chip shows only with an Edge voice; choosing a Gemini voice clears it | | |
| D-4 | Library → Voice cards | Save a speaker's voice as a card, apply it in another project | Name, voice, tone and speed come back; the same name replaces the card | | |
| D-5 | Export | Dub with removed voices, then Shorts | Music and effects kept, no original voices; the Short exports | | |

## 6. Movie Recap (U-6d, U-3, U-4)

| # | Where | Do | Expected | Phone | PC |
|---|---|---|---|---|---|
| R-1 | Style → Audio | **Remove the movie's voices** on, movie sound Low | Export runs voice removal first; the recap has the movie's music without its voices | | |
| R-2 | Watch | Turn Watch on | Off by default; a cost card for this video at 1 fps and 0.5 fps before confirm; never runs by itself | | |
| R-3 | Shorts ideas / Export → Shorts | Make a Short | Same card as Subtitles and Dubbing | | |

## 7. Voice & Audio (U-6b, U-6e)

| # | Where | Do | Expected | Phone | PC |
|---|---|---|---|---|---|
| V-1 | Separate voices and music | Pick a song or video | Two files (voice, music) saved; both open in the device's player | | |
| V-2 | Clean up sound → Reduce noise | **Speech (RNNoise)** | Offered without a flag; the cleaned file saves | | |
| V-3 | Text → voice | Speak and save wav / m4a | Files save to Music; the m4a is listed as sound, not video | | |

## 8. Sign-off

| Field | Value |
| --- | --- |
| Rows FAIL (issue links) | |
| Rows N/A and why | |
| Owner's go (date, words) | |

After the go: the `v1.0.0` tag / `.github/release-tag.txt`, the GitHub Release with the three packages, then the freeze
(PLAN F7).
