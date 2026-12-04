Installs over v0.4.x — on Android tap **Update** (same signing key, no data lost); on a PC install over the old app.
Projects, the Library and settings stay in `~/.autoflow` (Windows `%USERPROFILE%\.autoflow`).

## Auto Flow v1.0.0

The first full release: every tool that was built is in its step, with no Labs flags — what did not pass its test was
removed (Phase 15, "ship or delete").

### Packages

| File | For | Notes |
|---|---|---|
| `autoflow-1.0.0-<sha>.apk` | Android 8.0+ (arm64) | release build; ffmpeg built in; signed with the app's stable key |
| `AutoFlow-1.0.0-<sha>-unsigned-setup.exe` | Windows 10 / 11 (x64) | per-user install, no admin; **unsigned** — SmartScreen warns ("More info → Run anyway") |
| `autoflow_1.0.0_amd64.deb` | Debian / Ubuntu (x64) with a desktop | `sudo apt install ./autoflow_1.0.0_amd64.deb` |

Each file has a `.sha256` beside it. On a PC, playback needs VLC 3.0.x (64-bit) and the render needs ffmpeg — Settings →
Diagnostics → **Check everything** says what is missing. Still frames and Exact frame work without VLC.

### What is new since v0.4

- **Free first, on the device** — Subtitles' Source card offers on-device **Transcribe** for Chinese speech and on-device
  **Read burned-in subtitles** for Chinese subtitles, with no AI request (models ≈ 240 MB / ≈ 22 MB, downloaded once);
  other languages use Gemini as before.
- **Remove voices, keep music & effects** — on the device: Dubbing's new default background, Movie Recap's
  **Remove the movie's voices**, and Voice & Audio → **Separate voices and music**. The models (≈ 83 MB) download once,
  with their size and licences shown first.
- **Quick Subtitles and Quick Dub** on Home, like Quick Recap: one confirm, then it runs to the export draft by itself.
- **Speakers in Dubbing** — Find speakers, a voice per speaker, Check lines; **voice cards** in the Library keep a
  character's voice, tone and speed for the next project.
- **Elder** voice tone for the free Edge voices (Thiha, Nilar).
- **Shorts** — Export → Shorts in Movie Recap, Subtitles and Dubbing: up to five 30 / 45 / 60 s clips from the project's
  own times, no AI.
- **Watch** in Movie Recap is a visible opt-in with its cost shown first; **Speech (RNNoise)** noise reduction has no flag.
- **Home shows only tools that work on this device**; Settings → Diagnostics → **Check everything** and
  **Diagnostic report**; the app tells you when a newer release is out.
- **Fewer tokens** — burned-in subtitles read only the strips that changed, the cheaper model where it scored as well,
  requests ordered for Gemini's cache, and **Manual AI** on every AI confirm card.
- **Linux package** — a `.deb` beside the Windows installer.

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
