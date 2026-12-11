Installs over v1.0.1 or v1.0.0 — on Android tap **Update** (same signing key, no data lost); on a PC install over the old app.
Projects, the Library and settings stay in `~/.autoflow` (Windows `%USERPROFILE%\.autoflow`).

## Auto Flow v1.0.2

Picture and sound that stay in step, long dubs, Word karaoke, safer AI keys and runs, and many fixes since v1.0.1.

### Packages

| File | For | Notes |
|---|---|---|
| `autoflow-1.0.2-<sha>.apk` | Android 8.0+ (arm64) | release build; ffmpeg built in; signed with the app's stable key |
| `AutoFlow-1.0.2-<sha>-unsigned-setup.exe` | Windows 10 / 11 (x64) | per-user install, no admin; **unsigned** — SmartScreen warns ("More info → Run anyway") |
| `autoflow_1.0.2_amd64.deb` | Debian / Ubuntu (x64) with a desktop | `sudo apt install ./autoflow_1.0.2_amd64.deb` |

Each file has a `.sha256` beside it. On a PC, playback needs VLC 3.0.x (64-bit) and the render needs ffmpeg — Settings →
Diagnostics → **Check everything** says what is missing. Still frames and Exact frame work without VLC.

### What is new

- **Picture and sound in step** — Movie Recap and Music Video cut on exact frames (60 cuts no longer leave the picture a
  second behind); a video whose sound starts before or after its picture (phone and screen recordings, MPEG-TS
  captures) stays in step; a voice take's leading silence is no longer played or counted as speech.
- **Sync check** — every Movie Recap, Music Video, dub and burned-subtitle export is read back (frames, sound length,
  where the sound starts); a video out of step shows a warning, in Burmese too, and is still saved.
- **Word karaoke** — a project switch (off by default) lights each syllable of a burned caption as it is heard, never
  inside a Burmese syllable; the preview and Exact frame show what the export burns.
- **Dub line timing and voice offset** — each Dub script line's ⋯ menu has Start and End, Move line ±0.1 s, Shift times
  with Undo and Redo, and a voice offset from −1 s to +2 s; a timing edit keeps the approval and the takes. In Movie
  Recap each block's voice lead can be set from 0 to 1 s.
- **Dubbing past 10 minutes** — a longer video opens a card with the whole dub's estimate (lines, tokens, a US dollar
  hint, the time with Edge and with Gemini voices, the disk it needs, the run budget) and Continue saves the consent.
  Long work no longer starts again from zero: the dub voice is made in windows of about 10 minutes (an edited line
  makes only its window again), the sound is mixed once and reused by a new look or a resumed export, voice removal
  goes on from the first window not made, and a burned picture of 20 minutes or more is made in 10-minute pieces that
  a new Export keeps.
- **Run budget on every paid run** — every paid confirm card says when its run passes Settings → AI's token budget, and
  long jobs check it before each part; a part that paused counts what it used.
- **Freeze frame and Recommended fit** — Freeze frame holds the block's last frame and fades the movie sound; the script
  prompt, Too long and the fit chip count one budget, so scripts fit their scenes.
- **Android's 6-hour background limit** — an AI job or render that reaches it pauses and goes on by itself when Auto
  Flow is opened.
- **Check everything** — asks every saved Gemini key, speaks one line with the Gemini voice, and checks the Chatbox AI
  Transcribe model; the Gemini and Chatbox AI keys open from one **API keys** row.
- **Multiple Gemini keys** — Settings → AI & keys holds up to five Gemini keys, used in order. A key at its daily limit
  hands the work to the next one, a key Google refuses is skipped, and each key's requests today are shown. When every
  key is at its daily limit the job pauses until midnight Pacific with Resume.
- **Cost before every AI run** — Write script, Translate, Speak, Shorten, Generate storyboard and the other AI actions
  show ≈ tokens and requests on their confirm. Edge voices and Manual AI show none.
- **New app icon** — the owner's logo on the Android launcher (also as a themed icon), the Windows installer, Start
  menu and taskbar, the Linux menu and the window's title bar.
- **Recap caption fit** — Movie Recap's captions get the Lines (1 / 2) and Length (Short / Long) chips of the other
  tools. Hand-tuned chunk times go back to automatic when a block's number of chunks changes.
- **Captions that fit** — every tool breaks caption lines by their real width in the caption font, never inside a
  syllable, numbers with the next word, two lines balanced. Long uses the whole safe width, Short about two thirds;
  9:16 and 1:1 start with two Long lines, 16:9 with one Short line. Big custom sizes stay inside the safe area.
- **Caption position** — Bottom / Middle / Top, 1 % nudges, Reset and dragging on the preview, saved in the project,
  presets and Brand Kits; the caption always stays inside the frame and keeps clear of a bottom logo.
- **Preview = render** — one box with the same padding, the same outline, the same line spacing, the same place.
- **Config only** — the Render package card makes a package without the big videos; Open package asks for them and
  checks each by size and length.
- **Quick tool tiles** — on Home, Quick Subtitles and Quick Dub are the Subtitles and Dubbing tiles with one Lightning
  badge.
- **Calmer screens** — longer explanations (voice speed, Shorts, Watch, on-device models, Chatbox AI) sit behind an ⓘ.

### What is fixed

- **AI keys and requests** — a key goes only to its own service (a crafted `models.json` or `upload.json` can no longer
  send it elsewhere); a busy Gemini key hands work to a free key after at most a minute; a key Google answers with 403
  hands work on instead of stopping; daily limits reset at midnight Pacific in summer too; Movie Recap's Edge voices go
  at Edge's own pace (about 6.7× faster); an Edge line is asked once more after a blip; a lost connection pauses with
  Resume and a timed-out request is not paid twice; Chatbox AI asks about a refused extra only once.
- **Counts and prices** — Usage counts every token of Transcribe and Gemini voices (thinking and cached too), a request
  that never left is not counted, and the dub card prices Gemini voices at their own published rate.
- **Your files are safe** — a damaged `library.json` is never wiped; a Library file, render package or AI job cannot
  name a file outside Auto Flow's folders; a damaged number no longer stops a render; a movie copy that would not fit
  is refused before it starts.
- **Work that always ends** — buttons and busy states come back after a failure or a stop, and a render stays with its
  project when another project is opened.
- **Diagnostic report** — masks more secrets and keys no longer saved (headers, JSON fields, `Bearer` values).
- **Android in your language** — the crash screen, notifications and their channel names follow the app's language;
  sharing works from the app's internal folder; two quick taps no longer lose a pick.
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
- A dub past **10 min** asks for consent on its estimate card; the token, US dollar and time figures are estimates
  (Gemini voices at their published rate), and on a phone Android's 6-hour background limit pauses a long dub until
  Auto Flow is opened again.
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
