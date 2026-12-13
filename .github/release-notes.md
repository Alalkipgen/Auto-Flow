Installs over v1.0.2, v1.0.1 or v1.0.0 — on Android tap **Update** (same signing key, no data lost); on a PC install over the old app.
Projects, the Library and settings stay in `~/.autoflow` (Windows `%USERPROFILE%\.autoflow`).

## Auto Flow v1.1.0

Import a video from a YouTube, Facebook, TikTok or file link, a Download Page with one-tap updates on Android, free on-device Burmese voices and speech, and My voice on computers.

### Packages

| File | For | Notes |
|---|---|---|
| `autoflow-1.1.0-<sha>.apk` | Android 8.0+ (arm64) | release build; ffmpeg and `qjs` built in; signed with the app's stable key |
| `AutoFlow-1.1.0-<sha>-unsigned-setup.exe` | Windows 10 / 11 (x64) | per-user install, no admin; **unsigned** — SmartScreen warns ("More info → Run anyway") |
| `autoflow_1.1.0_amd64.deb` | Debian / Ubuntu (x64) with a desktop | `sudo apt install ./autoflow_1.1.0_amd64.deb` |
| `AutoFlow-1.1.0-desktop-source.zip` | the Windows and Linux packages' source | GPL-3.0 corresponding source (VLCJ) |

Each file has a `.sha256` beside it, and the [Download Page](https://alalkipgen.github.io/Auto-Flow/) lists them with
install steps. On a PC, playback needs VLC 3.0.x (64-bit) and the render needs ffmpeg — Settings → Diagnostics →
**Check everything** says what is missing.

### What is new

- **Link import** — **Pick a video** opens a dialog: paste a link to a public YouTube, Facebook or TikTok video or a
  direct video file, tick that you own it or may use it, and the app looks it up signed out, shows its quality and
  size, downloads it (going on after a break), joins picture and sound without re-encoding and imports it like a picked
  file. **Pick a file** opens the usual picker. On Android, share a link to Auto Flow and the video lands in the Inbox.
  No cookie of yours is ever sent; a site that breaks can be stopped with a message without an app update.
- **Download Page and updates** — <https://alalkipgen.github.io/Auto-Flow/> lists every package with its size and
  SHA-256. Home says when a newer version is out; on Android **Update** downloads it, checks the file and its signing
  key and opens Android's installer; on a computer it opens the Download Page.
- **Model mirror** — on-device models and tools also come from a second copy, checked by the same SHA-256.
- **On-device Burmese voices (Nara Mini)** — Shoon, Thazin, Ko Banyar and Htet Myat read Burmese on the phone or the PC
  with no key and no internet once downloaded (190 MB per voice), with a sample before the download.
- **On-device Burmese speech (Nara SAR)** — Burmese videos are transcribed on the phone or the PC, free and offline once
  the 366 MB model is downloaded (6.9 % of syllables wrong on our test, against Gemini's 14.6 %).
- **More on-device speech** — Cantonese, Thai and Hindi with Qwen3-ASR; Parakeet for English; Qwen3-ASR 0.6B and 1.7B
  for Chinese, Japanese and Korean. Each is a choice after Gemini with a Detail sheet (mistakes per language, timing,
  what it needs, how it fits this device), checked against this device's memory and space before a download.
- **My voice (computers)** — on Windows and Linux a Burmese voice can be cloned from a 10–30 s clip of your own voice
  (VoxCPM2), after you confirm the voice is yours or that you may use it; the clip stays on the PC.
- **Quick runs in the background** — on Android 12+ a Quick Subtitles or Quick Dub run goes on with the screen off, with
  a quiet notification that shows its step.
- **Try the first 2 minutes** — with on-device speech, the Transcribe card can hear the first 2 minutes first and show
  what it heard; nothing is saved or sent.

Everything in this release is listed in
[CHANGELOG.md](https://github.com/Alalkipgen/Auto-Flow/blob/main/CHANGELOG.md#v110).

### Known limits

- Link import takes **public** videos only, looked up signed out: a private, age-checked or region-blocked video says
  so and asks to download it another way. Sites change their pages; when one breaks, it is stopped with a message until
  a fix. The Link gate (31 links) was run on Linux; Windows and Android use the same code.
- My voice on phones stays hidden until it has run 10 minutes of speech on a real phone (Self-test → My voice).
- The Windows installer is not code-signed.
- The `.deb` adds a menu entry; on a Linux system without a desktop menu the install stops with "No writable system
  menu directory found" — `sudo mkdir -p /usr/share/desktop-directories` and install again.
- The Edge voices are Microsoft's free read-aloud service with no key — unofficial; if it refuses, the job says so and a
  Gemini voice can be used.

### Licences

Auto Flow's source is MIT. The Windows and Linux packages include VLCJ (GPL-3.0), so they are distributed under GPL-3.0
with the matching source zip on this release; the APK runs a GPL-2.0-or-later ffmpeg as a separate program. Link import
uses YFT's libraries (MIT), the yt-dlp ejs scripts (Unlicense) and quickjs-ng (MIT). Every library, model, font and
service: [docs/THIRD-PARTY.md](https://github.com/Alalkipgen/Auto-Flow/blob/main/docs/THIRD-PARTY.md).
