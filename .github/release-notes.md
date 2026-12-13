Installs over v1.1.0, v1.0.2, v1.0.1 or v1.0.0 — on Android tap **Update** (same signing key, no data lost); on a PC install over the old app.
Projects, the Library and settings stay in `~/.autoflow` (Windows `%USERPROFILE%\.autoflow`).

## Auto Flow v1.2.0

Movie Recap scripts that fit each voice's own pace, film moments that let the movie speak, a film's plot from Wikipedia, and ✨ Shorten for blocks that do not fit.

### Packages

| File | For | Notes |
|---|---|---|
| `autoflow-1.2.0-<sha>.apk` | Android 8.0+ (arm64) | release build; ffmpeg and `qjs` built in; signed with the app's stable key |
| `AutoFlow-1.2.0-<sha>-unsigned-setup.exe` | Windows 10 / 11 (x64) | per-user install, no admin; **unsigned** — SmartScreen warns ("More info → Run anyway") |
| `autoflow_1.2.0_amd64.deb` | Debian / Ubuntu (x64) with a desktop | `sudo apt install ./autoflow_1.2.0_amd64.deb` |
| `AutoFlow-1.2.0-desktop-source.zip` | the Windows and Linux packages' source | GPL-3.0 corresponding source (VLCJ) |

Each file has a `.sha256` beside it, and the [Download Page](https://alalkipgen.github.io/Auto-Flow/) lists them with
install steps. On a PC, playback needs VLC 3.0.x (64-bit) and the render needs ffmpeg — Settings → Diagnostics →
**Check everything** says what is missing.

### What is new

- **Voice pace** — Movie Recap learns how fast each voice really speaks from the project's current takes (at least
  30 s of speech). **✨ Write script**, lint's Too long and the Fit check then size each scene for that voice
  (3–5 syllables a second, 4 until measured), so fast voices such as Thiha get fuller scripts. There is no setting.
- **🎬 Film moment** — switch it on in a block's Script card and the export plays the film's own sound there with no
  narration or caption, fading in and out, with the music ducked under it (also with "Remove the movie's voices").
  The block's text and takes are kept for when you turn it off.
- **Find plot** — under the Movie Recap summary, search English Wikipedia by the film's title and year, pick the right
  article, and its plot is added to the summary with "Source: Wikipedia (CC BY-SA 4.0)" and the link. Nothing is
  looked up until you search.
- **✨ Shorten for Recap** — a block whose voice is too long for every fit gets **✨ Shorten** (and the Fit check
  **✨ Shorten all that do not fit**): the AI writes a shorter text sized from the measured take, you compare old and
  new side by side and apply the ones you want.
- **Clips from the block's own take** — matching clips to the narration gives a block with a take the film that take
  needs, so fewer blocks need Freeze, Speed or Slow.
- **Saved Gemini marks** — a key at its daily limit, a model with no free quota or a refused key is remembered across
  restarts (by a short fingerprint, never the key), so the next run does not spend requests finding out again.

Everything in this release is listed in
[CHANGELOG.md](https://github.com/Alalkipgen/Auto-Flow/blob/main/CHANGELOG.md#v120).

### Known limits

- Voice pace needs at least 30 s of the voice's current takes in the project; until then a voice is planned at 4
  syllables a second. Its check measured Thiha and Nilar; the Gemini voices (Kore, Puck, Charon) were not measured
  because of Gemini's free daily speech limit, and Kore's pace is within 0.1 of the old 4.
- Find plot searches English Wikipedia only and needs a connection; the plot is Wikipedia's text, to be edited into
  your own words.
- A film moment's sound is heard in the export; the live preview shows a "🎬 Film moment" marker there.
- Link import takes **public** videos only, looked up signed out; a site that breaks is stopped with a message until a
  fix.
- My voice on phones stays hidden until it has run 10 minutes of speech on a real phone (Self-test → My voice).
- The Windows installer is not code-signed.
- The `.deb` adds a menu entry; on a Linux system without a desktop menu the install stops with "No writable system
  menu directory found" — `sudo mkdir -p /usr/share/desktop-directories` and install again.
- The Edge voices are Microsoft's free read-aloud service with no key — unofficial; if it refuses, the job says so and a
  Gemini voice can be used.

### Licences

Auto Flow's source is MIT. The Windows and Linux packages include VLCJ (GPL-3.0), so they are distributed under GPL-3.0
with the matching source zip on this release; the APK runs a GPL-2.0-or-later ffmpeg as a separate program. Link import
uses YFT's libraries (MIT), the yt-dlp ejs scripts (Unlicense) and quickjs-ng (MIT). Plots from Find plot are
Wikipedia's text under CC BY-SA 4.0, kept with their source line. Every library, model, font and service:
[docs/THIRD-PARTY.md](https://github.com/Alalkipgen/Auto-Flow/blob/main/docs/THIRD-PARTY.md).
