Installs over v1.0.1 or v1.0.0 — on Android tap **Update** (same signing key, no data lost); on a PC install over the old app.
Projects, the Library and settings stay in `~/.autoflow` (Windows `%USERPROFILE%\.autoflow`).

## Auto Flow v1.0.2

Fixes and small improvements for v1.0.1.

### Packages

| File | For | Notes |
|---|---|---|
| `autoflow-1.0.2-<sha>.apk` | Android 8.0+ (arm64) | release build; ffmpeg built in; signed with the app's stable key |
| `AutoFlow-1.0.2-<sha>-unsigned-setup.exe` | Windows 10 / 11 (x64) | per-user install, no admin; **unsigned** — SmartScreen warns ("More info → Run anyway") |
| `autoflow_1.0.2_amd64.deb` | Debian / Ubuntu (x64) with a desktop | `sudo apt install ./autoflow_1.0.2_amd64.deb` |

Each file has a `.sha256` beside it. On a PC, playback needs VLC 3.0.x (64-bit) and the render needs ffmpeg — Settings →
Diagnostics → **Check everything** says what is missing. Still frames and Exact frame work without VLC.

### What is new

- **Multiple Gemini keys** — Settings → AI & keys holds up to five Gemini keys, used in order. A key at its daily limit
  hands the work to the next one, a key Google refuses is skipped, and each key's requests today are shown. When every
  key is at its daily limit the job pauses until midnight Pacific with Resume.
- **Cost before every AI run** — Write script, Translate, Speak, Shorten, Generate storyboard and the other AI actions
  show ≈ tokens and requests on their confirm. Edge voices and Manual AI show none.
- **New app icon** — the owner's logo on the Android launcher (also as a themed icon), the Windows installer, Start
  menu and taskbar, the Linux menu and the window's title bar.
- **Recap caption fit** — Movie Recap's captions get the Lines (1 / 2) and Length (Short / Long) chips of the other
  tools; by default 9:16 and 1:1 show two Long lines, 16:9 one Short line. Chunk times dragged by hand go back to
  automatic when a caption's number of chunks changes.
- **Captions fit the frame** — every tool measures caption lines by width, so Long fills the safe width and Short about
  two thirds, the preview breaks the same lines as the export, large sizes stay inside the frame and clear of the logo,
  and 9:16 captions sit above the apps' buttons. Burmese lines no longer break inside a syllable or after a number.
- **Move the captions** — Position on every tool (Movie Recap, Dubbing, Subtitles, Music Video, Shorts): Bottom, Middle
  or Top, nudge ← ↑ ↓ →, or drag them on the preview; saved in the project, caption presets and Brand Kits.
- **Subtitles caption style** — Video with subtitles gets Dubbing's caption style card (colours, XL, custom size,
  outline); Both shows the original with the Burmese under it.
- **Config only** — the Render package card makes a package without the big videos; Open package asks for them and
  checks each by size and length.
- **Quick tool tiles** — on Home, Quick Subtitles and Quick Dub are the Subtitles and Dubbing tiles with one Lightning
  badge.
- **Calmer screens** — longer explanations (voice speed, Shorts, Watch, on-device models, Chatbox AI) sit behind an ⓘ.

### What is fixed

- **Smart Fit on any system language** — on a phone or computer set to Burmese, a render that sped up a voice or slowed
  a clip failed; it now works.
- **Renders in the background** — when Android stopped a render it started the whole render again; it now ends and says
  why, and Quick Subtitles and Quick Dub wait while the app is in the background.
- **Closing the computer app stops its work** — closing during a render left ffmpeg running; closing now stops the
  render and the AI jobs, which go on the next time the app opens.
- **Android** — picking a big movie no longer freezes the app; a refused background AI job pauses with Resume instead of
  staying "Queued"; a crash at start shows the saved report; the paused Recap preview stops copying the same picture.
- **Crashes** — Background image before a picture is chosen, tiny segmented choices and synced lyrics past the song's
  end no longer close the app or stop the storyboard.
- **Computer** — a project can no longer be deleted while its render runs; a voice recording that could not be saved
  says so.
- **Tools and downloads** — tools end cleanly, a cancel while measuring loudness is a cancel, and an on-device model
  download the server will not resume starts again.

Everything in this release is listed in
[CHANGELOG.md](https://github.com/Alalkipgen/Auto-Flow/blob/main/CHANGELOG.md#v102).

### Known limits

- On-device speech and burned-in subtitles are offered for **Chinese only**; English, Japanese, Korean and Burmese use
  Gemini (they did not pass the on-device accuracy gate).
- Dubbing takes a video of up to **10 min**. A longer limit (45 min) needed the token-cost gate, and Dubbing did not
  pass it (with on-device speech it still costs 46 % of today's tokens, the gate asks 30 % or less).
- The Windows installer is not code-signed.
- The `.deb` adds a menu entry; on a Linux system without a desktop menu the install stops with "No writable system
  menu directory found" — `sudo mkdir -p /usr/share/desktop-directories` and install again.
- The Edge voices are Microsoft's free read-aloud service with no key — unofficial; if it refuses, the job says so and a
  Gemini voice can be used.
- Phone speed and memory for the on-device steps were measured on CI runners; the phone figures come from the v1.0 QA
  session (`V1-QA.md` beside the APK).

### Licences

Auto Flow's source is MIT. The Windows and Linux packages include VLCJ (GPL-3.0), so they are distributed under GPL-3.0
with the matching source beside each CI build; the APK runs a GPL-2.0-or-later ffmpeg as a separate program. Every
library, model, font and service: [docs/THIRD-PARTY.md](https://github.com/Alalkipgen/Auto-Flow/blob/main/docs/THIRD-PARTY.md).
