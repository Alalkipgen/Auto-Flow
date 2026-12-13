<p align="center">
  <img src="docs/brand/AutoFlow-Logo.svg" width="112" height="112" alt="Auto Flow logo">
</p>

<h1 align="center">Auto Flow</h1>

<p align="center">
  A personal Burmese video studio for Android, Windows and Linux.<br>
  Android၊ Windows နဲ့ Linux အတွက် ကိုယ်ပိုင် မြန်မာ ဗီဒီယို စတူဒီယို
</p>

<p align="center">
  <a href="https://github.com/Alalkipgen/Auto-Flow/releases/latest"><img src="https://img.shields.io/github/v/release/Alalkipgen/Auto-Flow?label=release" alt="Latest release"></a>
  <img src="https://img.shields.io/badge/platforms-Android%20%C2%B7%20Windows%20%C2%B7%20Linux-informational" alt="Platforms: Android, Windows, Linux">
</p>

<p align="center">
  <a href="https://alalkipgen.github.io/Auto-Flow/"><img src="https://img.shields.io/badge/Download-Auto_Flow-7c3aed?style=for-the-badge" alt="Download Auto Flow"></a><br>
  <sub>Windows: not code-signed (SmartScreen → More info → Run anyway). A computer also needs VLC and ffmpeg — see <a href="#install">Install</a>.</sub>
</p>

<p align="center">
  <img src="docs/readme/subtitles.svg" width="900" alt="The Subtitles editor on a computer, in Burmese: a line shown on the video and the list of lines">
</p>

## မြန်မာလို

Auto Flow က Movie Recap၊ စာတန်းထိုး၊ အသံ အစားထိုး (Dubbing)၊ Music Video နဲ့ အသံ ပြင်ဆင်ခြင်းကို
တစ်နေရာတည်းမှာ စုထားတဲ့ မြန်မာ ဗီဒီယို စတူဒီယိုပါ။ ဖုန်း (Android) နဲ့ ကွန်ပျူတာ (Windows၊ Linux)
နှစ်မျိုးလုံးမှာ သုံးလို့ရပြီး project တွေကို ကိုယ့်စက်ထဲမှာပဲ သိမ်းပါတယ်။ AI အတွက် ကိုယ်ပိုင် Gemini API key
(အခမဲ့) ကို သုံးပြီး key ကို ကိုယ့်စက်ထဲမှာပဲ သိမ်းပါတယ်။ Auto Flow အတွက် အကောင့်ဖွင့်စရာ မလိုပါဘူး။

**စတင်သုံးရန် ၃ ဆင့်**

1. [Download Page](https://alalkipgen.github.io/Auto-Flow/) ကနေ ဖုန်းဆိုရင် `.apk`၊ Windows ဆိုရင်
   `-setup.exe`၊ Debian / Ubuntu ဆိုရင် `.deb` ဖိုင်ကို ဒေါင်းပါ။
2. Install လုပ်ပါ။ Android က အခြားနေရာက app ထည့်ခွင့် (Install unknown apps) တောင်းရင် ခွင့်ပြုပါ။ Windows မှာ
   SmartScreen ပေါ်လာရင် **More info → Run anyway** ကို နှိပ်ပါ။ ကွန်ပျူတာမှာ VLC နဲ့ ffmpeg ကို သီးသန့် ထည့်ထားရပါမယ်။
3. [Google AI Studio](https://aistudio.google.com/apikey) မှာ အခမဲ့ Gemini API key ယူပြီး app ရဲ့
   **ဆက်တင် → AI နှင့် Key များ** မှာ ထည့်ပါ။ Linux မှာတော့ key သိမ်းလို့ မရပါဘူး — Manual AI နဲ့ Edge အသံတွေကိုပဲ
   သုံးလို့ရပါတယ်။

## What it makes

| Tool | What it makes |
|---|---|
| **Movie Recap** | a short Burmese retelling of a movie: pick scenes, write the narration with Gemini or by hand, voice it, add captions, layers and music, export. Quick Recap does it in one flow and stops for your approval. |
| **Music Video** | a storyboard and English shot prompts from a song's lyrics, handed to Google Flow by hand; the clips come back and are cut to the song with lyrics. |
| **Subtitles** | subtitles from a track in the video, an `.srt`, transcription or burned-in text; edit, translate to Burmese, export `.srt` or a video with subtitles. |
| **Dubbing** | Burmese voices over a video of up to 10 minutes: translate, approve the lines, a voice per speaker, captions, boxes, watermark and music. |
| **Voice & Audio** | text to Burmese speech, clean up a recording, change a video's sound, separate voices from music. |

Free and offline once its model is downloaded: Burmese and Chinese speech to text, four Burmese voices, Chinese
burned-in subtitles and voice removal; English, Japanese and Korean speech as choices; on a PC, a Burmese voice
cloned from your own clip (My voice). Each model's card shows its accuracy against Gemini before you download it.

<p align="center">
  <img src="docs/readme/phone.svg" width="720" alt="On a phone, in Burmese: Home with every tool, the Subtitles editor and Dubbing's lines to approve">
</p>

## Install

Download from the [Download Page](https://alalkipgen.github.io/Auto-Flow/) (sizes, SHA-256 and install
steps) or from [GitHub Releases](https://github.com/Alalkipgen/Auto-Flow/releases/latest).

| Platform | File | Needs |
|---|---|---|
| Android 8.0+ (arm64) | `autoflow-<version>-<sha>.apk` | — |
| Windows 10 / 11 (x64) | `AutoFlow-<version>-<sha>-unsigned-setup.exe` (not code-signed: SmartScreen → More info → Run anyway) | VLC 3.0.x (64-bit) for playback, ffmpeg for rendering |
| Debian / Ubuntu (x64) | `autoflow_<version>_amd64.deb` (`sudo apt install ./autoflow_…deb`) | VLC 3.0.x, ffmpeg. Linux cannot save a Gemini key: Manual AI and Edge voices only |

Settings → Diagnostics → **Check everything** says what is missing. Updates install over the old
version and keep your projects, Library and settings (`~/.autoflow`). Each file has a `.sha256`.

## How it works

- AI runs on **your own Gemini API key** (free tier; Settings → API keys holds up to five, used in
  order), stored only on your device — Android Keystore or Windows DPAPI; Linux cannot save a key.
  Chatbox AI and Microsoft Edge's free voices are optional. Every paid or quota-using step shows its
  cost and asks first. Some steps run on the device with no request
  (Chinese speech and subtitles, voice removal).
- Auto Flow does not make video with AI. Music Video shots are made in Google Flow by hand — no
  automation.
- Rendering is ffmpeg: built into the Android app, installed separately on a PC.
- No accounts, no server. A project is a folder; nothing is uploaded except what an AI step sends.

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
| [docs/PLAN.md](docs/PLAN.md) | where things stand, open decisions, the on-device models, what was closed |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | modules, project format, AI layer, rendering |
| [docs/DESIGN.md](docs/DESIGN.md) | the Glass UI, layout, screens, app language |
| [docs/specs/](docs/specs/) | one spec per tool, plus Burmese quality |
| [docs/DECISIONS.md](docs/DECISIONS.md) | settled decisions and why |
| [docs/GLOSSARY.md](docs/GLOSSARY.md) | feature names; old labels and documents |
| [docs/TESTING.md](docs/TESTING.md) · [docs/RELEASE.md](docs/RELEASE.md) · [docs/V1-QA.md](docs/V1-QA.md) | tests and CI · releases · the phone and PC checklist |
| [CHANGELOG.md](CHANGELOG.md) | what changed in each version |

## Licence

MIT ([LICENSE](LICENSE)).

The Auto Flow logo (`docs/brand/` and the app icons made from it) is not under the MIT licence: it is
the owner's, and other projects may not use it without permission.

The UI icons are Phosphor Icons 2.1 (MIT, © 2023 Phosphor Icons), copied into the source as Compose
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
