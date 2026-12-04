# Auto Flow

A personal Burmese video studio for Android, Windows and Linux. **v1.0.0** —
[download from Releases](https://github.com/Alalkipgen/Auto-Flow/releases).

| Tool | What it makes |
|---|---|
| **Movie Recap** | a short Burmese retelling of a movie: pick scenes, write the narration with Gemini or by hand, voice it, add captions, layers and music, export. Quick Recap does it in one flow and stops for your approval. |
| **Music Video** | a storyboard and English shot prompts from a song's lyrics, handed to Google Flow by hand; the clips come back and are cut to the song with lyrics. |
| **Subtitles** | subtitles from a track in the video, an `.srt`, transcription or burned-in text; edit, translate to Burmese, export `.srt` or a video with subtitles. |
| **Dubbing** | Burmese voices over a video of up to 10 minutes: translate, approve the lines, a voice per speaker, captions, boxes, watermark and music. |
| **Voice & Audio** | text to Burmese speech, clean up a recording, change a video's sound, separate voices from music. |

How it works:
- AI runs on **your own Gemini API key** (free tier), stored only on your device; Chatbox AI and
  Microsoft Edge's free voices are optional. Every paid or quota-using step shows its cost and asks
  first. Some steps run on the device with no request (Chinese speech and subtitles, voice removal).
- Auto Flow does not make video with AI. Music Video shots are made in Google Flow by hand — no
  automation.
- Rendering is ffmpeg: built into the Android app, installed separately on a PC.
- No accounts, no server. A project is a folder; nothing is uploaded except what an AI step sends.

## Install

| Platform | File | Needs |
|---|---|---|
| Android 8.0+ (arm64) | `autoflow-<version>-<sha>.apk` | — |
| Windows 10 / 11 (x64) | `AutoFlow-<version>-<sha>-unsigned-setup.exe` (not code-signed: SmartScreen → More info → Run anyway) | VLC 3.0.x (64-bit) for playback, ffmpeg for rendering |
| Debian / Ubuntu (x64) | `autoflow_<version>_amd64.deb` (`sudo apt install ./autoflow_…deb`) | VLC 3.0.x, ffmpeg |

Settings → Diagnostics → **Check everything** says what is missing. Updates install over the old
version and keep your projects, Library and settings (`~/.autoflow`). Each file has a `.sha256`.

## Build from source

Kotlin Multiplatform with Compose Multiplatform; JDK 21 or newer.

```sh
./gradlew check                          # tests with fake AI providers, no keys
./gradlew :app-desktop:run               # run the desktop app
./gradlew :app-android:assembleDebug     # build an APK
```

See [TESTING.md](docs/TESTING.md) for the full CI command and live AI runs.

## Documents

| Read | For |
|---|---|
| [AGENTS.md](AGENTS.md) | rules for anyone (or any agent) changing the code |
| [docs/PLAN.md](docs/PLAN.md) | where things stand, open decisions, backlog |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | modules, project format, AI layer, rendering |
| [docs/DESIGN.md](docs/DESIGN.md) | the Glass UI, layout, screens, app language |
| [docs/specs/](docs/specs/) | one spec per tool, plus Burmese quality |
| [docs/DECISIONS.md](docs/DECISIONS.md) | settled decisions and why |
| [docs/GLOSSARY.md](docs/GLOSSARY.md) | feature names; old labels and documents |
| [docs/TESTING.md](docs/TESTING.md) · [docs/RELEASE.md](docs/RELEASE.md) · [docs/V1-QA.md](docs/V1-QA.md) | tests and CI · releases · the phone and PC checklist |
| [CHANGELOG.md](CHANGELOG.md) | what changed in each version |

## Licence

MIT.

The app icons are Phosphor Icons 2.1 (MIT, © 2023 Phosphor Icons), copied into the source as Compose
vectors (`ui/.../icons/AfIcons.kt`); the licence text ships in both apps as
`licenses/PHOSPHOR-ICONS.txt`. Speech (RNNoise) in Clean up sound uses RNNoise's original model
(BSD-3-Clause, © Mozilla, Jean-Marc Valin, Xiph.Org Foundation, Mark Borgerding), shipped unchanged as
`config/denoise/rnnoise-std.rnnn` with its licence `config/denoise/LICENSE-rnnoise.txt` in both apps.

The Android APK bundles a GPL-2.0-or-later ffmpeg build (with libx264), run as a separate program;
its pinned sources and build script are in `tools/ffmpeg-android/`, and the APK carries its licence
texts and build info.

Every library, on-device model, font and online service with its licence:
[docs/THIRD-PARTY.md](docs/THIRD-PARTY.md) (also in both apps as `licenses/THIRD-PARTY.md`).

Desktop builds (the Windows EXE and the Linux `.deb`) include VLCJ 4.8.3 (GPLv3). The combined
desktop binary is distributed under GPLv3, not MIT-only; see `app-desktop/src/main/resources/licenses/`.
The application source remains available under MIT. CI supplies the matching application source and
pinned VLCJ/JNA sources beside each installer. Native VLC is **not** bundled: playback requires a
separate 64-bit VLC 3.0.x installation; still frames and Exact frame do not require VLC.
