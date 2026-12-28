# Third-party software, models, fonts and services — Auto Flow v1.2.0

Auto Flow's own source is MIT ([README](../README.md#licence)). What the v1.2.0 packages contain, or download on first
use, keeps its own licence; the texts ship in the apps under `licenses/` (desktop resources, Android assets) and beside
each file listed here. Versions are the pinned ones (`gradle/libs.versions.toml`, `config/models.json`,
`tools/ffmpeg-android/`). This page is the release's notice list.

## What decides the licence of each package

| Package | Licence of the combined binary | Why |
|---|---|---|
| Windows EXE, Linux `.deb` | **GPL-3.0** | links VLCJ 4.8.3 (GPL-3.0); the matching application source and the pinned VLCJ / JNA sources come with every CI build (`desktop-corresponding-source`). Native VLC is not included. |
| Android APK | MIT app + **GPL-2.0-or-later** ffmpeg run as a separate program | the bundled ffmpeg build (with libx264); its pinned sources and build script are `tools/ffmpeg-android/`, its licence texts and build info are inside the APK. llama.cpp's `llama-tts` (MIT), the program behind My voice on a phone that fits, is a separate program too (`tools/llama-tts-android.sh`), its licence and build info inside the APK. |

## Libraries in the apps

| Component | Version | Licence | Where |
|---|---|---|---|
| Kotlin standard library, kotlinx.coroutines, kotlinx.serialization | 2.4.21 / 1.11.0 / 1.12.0 | Apache-2.0 | all |
| Compose Multiplatform (JetBrains), AndroidX Activity / Navigation Event | 1.12.2 / 1.13.0 / 1.1.0 | Apache-2.0 | all |
| Ktor client (core, CIO, OkHttp, content negotiation, JSON) | 3.6.1 | Apache-2.0 | all |
| Koin | 4.2.2 | Apache-2.0 | all |
| sherpa-onnx (Java API, native libraries, C API) | 2.0.1 | Apache-2.0 | all — on-device speech, voice activity and voice removal |
| ONNX Runtime (inside sherpa-onnx's native libraries; used by the on-device OCR through its C API) | 1.28.2 | MIT | all |
| JNA, JNA Platform | 5.17.0 | Apache-2.0 / LGPL-2.1 (either) | all |
| AndroidX Media3 (Transformer, Effect, ExoPlayer, UI), WorkManager | 1.11.1 / 2.12.0 | Apache-2.0 | Android |
| ffmpeg (Auto Flow's own build) | 9.0.2 | GPL-2.0-or-later (with libx264) | Android (separate program; `licenses/` from the build inside the APK) |
| x264, FreeType, FriBidi, HarfBuzz, libass (inside that ffmpeg) | pinned in `tools/ffmpeg-android/versions.sh` (x264 `stable` b35605a, 2.15.0, 1.0.18, 15.1.0, 0.17.5) | GPL-2.0-or-later / FreeType License or GPL-2.0 / LGPL-2.1-or-later / MIT / ISC | Android |
| llama.cpp `llama-tts` (Auto Flow's own build) | commit `e43fe3ba` (2026-12-11), arm64 with dot-product instructions | MIT | Android (separate program for My voice; `llama-tts/licenses/` and `llama-tts/BUILDINFO.txt` inside the APK) |
| VLCJ, vlcj-natives | 4.8.3 | GPL-3.0 | Windows, Linux (`licenses/DESKTOP-PLAYBACK.txt`, `licenses/GPL-3.0.txt`) |
| Phosphor Icons | 2.1 | MIT | all (`licenses/PHOSPHOR-ICONS.txt`) |
| YFT libraries (`core-model`, `extractor-api`, `extractor-sites`, `youtube-solver`) | `lib-1` | MIT | all — link import (`licenses/LINK-IMPORT.txt`) |
| yt-dlp ejs solver scripts (inside `youtube-solver`), with meriyah and astring bundled | 0.9.0 / 7.4.2 / 1.9.0 | Unlicense / ISC / MIT | all — YouTube links (`licenses/LINK-IMPORT.txt`) |
| quickjs-ng `qjs` (static Linux builds; Windows build) | 0.18.0 | MIT | Android (`libqjs.so` in the APK), Windows and Linux (fetched on the first YouTube link from `models-1`) (`licenses/LINK-IMPORT.txt`) |
| Rabbit Converter `zg2uni` rules (Zawgyi → Unicode), ported to Kotlin | commit `081d464` | WTFPL-2.0 | all |
| RNNoise model `rnnoise-std.rnnn` | original | BSD-3-Clause | all (`config/denoise/LICENSE-rnnoise.txt`) |
| Nara Mini v1 frontend (Burmese letter-to-sound rules, mined rules, exceptions lexicon, number reading, names), ported to Kotlin | revision `3bb67349` | Apache-2.0 | all (`licenses/NARA-MINI.txt`); its parity test uses FLEURS Burmese transcripts (CC-BY-4.0, Google), tests only |

On a PC, ffmpeg and VLC are the user's own installs (Settings → Diagnostics → **Check everything** finds them); they are not in the EXE or the
`.deb`.

## On-device models (downloaded on first use, never bundled)

Each file is mirrored unchanged on this repository's prerelease `models-1` and checked by SHA-256 before use
(`config/models.json` → `onDevice`). The download card shows each model's size and licence before anything is
fetched.

| Model | Task | Licence | Upstream |
|---|---|---|---|
| SenseVoice Small (int8) | speech to text, zh / yue / en / ja / ko (default for Chinese; a labeled choice for ja / ko) | FunASR Model License 1.1 | https://github.com/FunAudioLLM/SenseVoice |
| Parakeet TDT 0.6B v2 (int8, sherpa-onnx's export) | speech to text, English (a choice after Gemini) | CC-BY-4.0 (credit: NVIDIA) | https://huggingface.co/nvidia/parakeet-tdt-0.6b-v2 |
| Qwen3-ASR 0.6B (int8, sherpa-onnx's release build of the Wasser1462/Qwen3-ASR-onnx export) | speech to text, zh / yue / ko / th (a choice for Chinese and Cantonese; labeled for Korean and Thai) | Apache-2.0 | https://huggingface.co/Qwen/Qwen3-ASR-0.6B |
| Qwen3-ASR 1.7B (int8, our export with the same scripts) | speech to text, zh / ja / ko / en / th / hi (choices; labeled for English, Thai and Hindi; Desktop only) | Apache-2.0 | https://huggingface.co/Qwen/Qwen3-ASR-1.7B |
| Nara SAR (int8), a fine-tune of Meta's omniASR-CTC-300M | speech to text, Burmese (the Burmese default); also times Burmese takes and reads them back on the device | Apache-2.0 (NOTICE kept on the mirror) | https://huggingface.co/YeeNyunn/nara-sar |
| Nara Mini v1 voices (Thazin, Shoon, Ko Banyar, Htet Myat; ONNX encoder + decoder each) | Burmese voice, text to speech (Shoon is the default free offline Burmese voice; the others are choices) | Apache-2.0 (NOTICE kept on the mirror) | https://huggingface.co/YeeNyunn/nara-mini-v1 |
| misaki US English lexicon (`us_gold.json`) | English words in Burmese lines, for the Nara Mini voices | Apache-2.0 | https://github.com/hexgrad/misaki |
| VoxCPM2 (backbone in Q4_K_M from ggml-org's BF16 GGUF; mmproj in Q8_0 converted from the original weights) | My voice: a Burmese voice cloned from the user's clip (a ⚠ choice, Desktop only) | Apache-2.0 | https://huggingface.co/openbmb/VoxCPM2 |
| My voice example (`voxcpm2.sample.wav` on `models-1`): two VoxCPM2 takes cloned from OpenSLR 80 speaker 5903 | played on the My voice card as an example of a cloned voice, labeled as another speaker; fetched only when the user taps Play | CC BY-SA 4.0 (from OpenSLR 80, Google) | https://openslr.org/80/ |
| llama.cpp `llama-tts` b13171 (ggml-org's release build, packed per system with the tag's LICENSE; the Windows build carries LLVM's OpenMP runtime `libomp.dll` with its licence, Apache-2.0 with LLVM exceptions) | runs VoxCPM2 for My voice, as its own process (Linux and Windows on x64); the Linux build needs the system's `libgomp1` and OpenSSL 3, the Windows build the Visual C++ runtime that the app's Java runtime carries | MIT | https://github.com/ggml-org/llama.cpp/releases/tag/b13171 |
| Silero VAD | voice activity | MIT | https://github.com/snakers4/silero-vad |
| PP-OCRv5 mobile (RapidOCR's ONNX export) + `ppocrv5_dict.txt` | burned-in subtitles (default for Chinese; a labeled choice for English) | Apache-2.0 | https://github.com/PaddlePaddle/PaddleOCR |
| Spleeter 2-stem (int8, sherpa-onnx's export) | voice removal | MIT | https://github.com/deezer/spleeter |
| UVR-MDX-Net 9482 | voice removal (with Spleeter) | MIT (credit: Ultimate Vocal Remover) | https://github.com/Anjok07/ultimatevocalremovergui |

## Fonts

| Font | Licence | Where |
|---|---|---|
| Noto Sans Myanmar Regular / Bold | SIL Open Font License 1.1 (`fonts/NotoSansMyanmar-OFL.txt`) | built into both apps |
| Pyidaungsu 2.5.3 Regular / Bold | free Myanmar Unicode font; open source, free to use and share — confirmed by the owner | built into both apps |

## Online services (used only with the user's own key or choice)

| Service | Used for | Terms |
|---|---|---|
| Google Gemini API | transcribe, translate, scripts, read back, OCR, Watch (the user's key) | Google's Gemini API terms |
| Microsoft Edge read-aloud voices (Thiha, Nilar) | free Burmese voices, no key — unofficial | Microsoft's service; it may refuse at any time, then the job fails visibly |
| English Wikipedia (Wikimedia Foundation) API | Find plot: a film's plot text for the Recap summary, only when the owner searches and picks an article; signed out, the app's User-Agent | Wikimedia's API terms; the text is CC BY-SA 4.0, kept with "Source: Wikipedia (CC BY-SA 4.0)" and the article's link |

## Media used only by tests and benches (not in any package)

*Tears of Steel*, *Sintel*, *Elephants Dream*, *Cosmos Laundromat* (Blender Foundation, CC BY 3.0), FLEURS (CC BY 4.0) —
downloaded by the live benches, never committed or shipped.
