Installs over v1.0.0 — on Android tap **Update** (same signing key, no data lost); on a PC install over the old app.
Projects, the Library and settings stay in `~/.autoflow` (Windows `%USERPROFILE%\.autoflow`).

## Auto Flow v1.0.1

A fix release for v1.0.0.

### Packages

| File | For | Notes |
|---|---|---|
| `autoflow-1.0.1-<sha>.apk` | Android 8.0+ (arm64) | release build; ffmpeg built in; signed with the app's stable key |
| `AutoFlow-1.0.1-<sha>-unsigned-setup.exe` | Windows 10 / 11 (x64) | per-user install, no admin; **unsigned** — SmartScreen warns ("More info → Run anyway") |
| `autoflow_1.0.1_amd64.deb` | Debian / Ubuntu (x64) with a desktop | `sudo apt install ./autoflow_1.0.1_amd64.deb` |

Each file has a `.sha256` beside it. On a PC, playback needs VLC 3.0.x (64-bit) and the render needs ffmpeg — Settings →
Diagnostics → **Check everything** says what is missing. Still frames and Exact frame work without VLC.

### What is fixed

- **Home no longer crashes on a computer** — on Windows and Linux, going back to Home (for example from Dubbing while
  Gemini speaks) could close the app with "Can't represent a width of 0 and height of 2147483647" once a project in
  Continue editing had a picture. The cards' picture now takes its size from the card only.
- **Crash log** — on Windows and Linux an error the app did not catch is saved to `~/.autoflow/logs/crash-<time>.txt`
  (the newest 10 are kept) before the error box, so a crash can be read later.
- **No more Fake AI switch** — the app always uses the real AI services. A fresh install now asks for a Gemini key on
  Home instead of answering with offline samples; Manual AI and Edge voices still work without a key. Check everything,
  the update check and the daily model list no longer skip anything in an offline mode. A settings file that still has
  the old switch loads as before.

Everything that came with v1.0.0 is listed in
[CHANGELOG.md](https://github.com/Alalkipgen/Auto-Flow/blob/main/CHANGELOG.md#v100).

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
