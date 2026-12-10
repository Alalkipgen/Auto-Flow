# Voice & Audio

The Voice & Audio tool turns text into Burmese speech, cleans up a recording, changes a video's sound
and separates voices from music. Voices are shared with Movie Recap and Dubbing. Why it works this
way: [DECISIONS.md](../DECISIONS.md#voice--audio-and-voices). Tool projects:
[subtitles.md](subtitles.md#tool-projects).

## Tasks

The task tiles are **Text → voice · Clean up sound · Video sound · Separate voices and music**. The
project is made at the first real step (Continue with text, or a picked file); `project.voice` keeps
the task, text, voice lock, tone, parts and the picked source.

### Text → voice

- Text field with character and part count. Parts split at `။ ? ! .` and line breaks, up to
  `tts.maxCharsPerPart` (500); editing re-splits, and only changed parts lose their take.
- Voice picker (saved voices and Library voice cards first), tone chips **Calm · Lively · News ·
  Story** (`tts.tones`), and **Elder** for Edge voices (each take made older-sounding on the device:
  lower pitch, about 15 % slower, warmer, limited).
- Pronunciation and numbers are applied before speaking. A take's key is the hash of the speech text
  + voice lock + tone; nothing is re-spoken until Speak.
- Parts list with ✓ / not voiced, ▶ and ↻. Sticky bar: m4a / wav, then **Speak N remaining parts**
  (confirm card with the real request count), then Save / Share. Parts are joined with a 300 ms gap.
  A part that changed after Start is skipped, and the end notice says how many were spoken and skipped.

### Clean up sound

Pick audio or video → **Shorten long pauses** (pauses over 700 ms cut to 350 ms) · **Reduce noise**
(with **Speech**, ffmpeg's `arnndn` with RNNoise's original model, where it can run) · **Even
loudness** (−14 LUFS) → Before / After on the first 30 s, then the full job → Save m4a / wav, Share.
Video input gives audio; put it back with Video sound → Replace.

### Video sound

- **Save the sound only** (copied when already AAC).
- **Replace the sound** — shorter audio is padded, longer audio cut; both are stated.
- **Add voice or music on top** — start, volume, and "Lower the original while it plays".

Every result says "The picture is not re-encoded" (`-c:v copy`).

### Separate voices and music

Shown only where on-device voice removal can run. Pick audio or video → the on-device card (models
downloaded once on request with their licences; too little free memory is said plainly, with Check
again) → **Separate** is one voice-removal task on the media queue (progress, Cancel, a Jobs row) →
two m4a files in `exports/voice-removal/`: **Music & effects** (3 dB lower under speech) and
**Voices**, each with play and Share / Save to Music (phone) or Open folder (computer). The same file
with the same models is reused.

The task works in windows of 10 minutes (each read with 10 s more on both sides for the engines,
from a whole tenth of a second): per window Spleeter, UVR, the VAD and the lowering, then its kept
part as a FLAC pair in the work folder (`<music>.part.m4a.work`), its first 50 ms crossfaded with the
window before. The windows are joined into the two m4a files at the end. Work files are one window's
(about 0.85 GB) plus the FLAC pairs (about 0.7 GB per hour), and memory does not grow with the
length. Free storage is checked before each window. A stop or a failure keeps the finished windows
and the next run starts at the first one not made; the work folder goes once both files are made,
and another source's work folder goes when a new run starts.

## Voices

| Source | Notes |
|---|---|
| Gemini TTS | the user's key; models from `config/models.json` `tts.candidates` that speak the language, first one by default; 3 requests a minute |
| Edge (Thiha, Nilar) | Microsoft Edge's free read-aloud voices, no key, 20 requests a minute (`tts.edge.rpm`); unofficial — a refusal fails the item visibly and Gemini stays available |
| Recorded | Android AAC/M4A, desktop 16-bit mono WAV |
| Imported | any audio file |

- **Voice lock:** model, voice and language of a take; the first take sets it and every later take
  uses exactly it. Changing it lists what would change and asks before re-speaking.
- **Voice cards** (Library → Voices): a character's voice, tone and speed kept for the next project.
- A busy service (429 / 5xx after retries) pauses the job with Resume; a 429 retry delay wins over the
  pacing.

## Media commands

| Use | Shape |
|---|---|
| Sound only | `-vn -c:a copy` (AAC → m4a), else `-c:a aac -b:a 160k`; wav = `pcm_s16le` |
| Replace sound | `-map 0:v:0 -map 1:a:0 -c:v copy -c:a aac -af apad -t <video length>` |
| Add on top | the mix / duck chain on `[0:a]` + the new input; `-c:v copy` |
| Pauses | `silencedetect`, then `atrim` + `concat` |
| Loudness | two-pass `loudnorm` (measure, then encode with the measured values) |
| Every read of the video's sound | source sound alignment: `-itsoffset` when the sound starts first, then `aresample=async=1:first_pts=0` (a sound that does not start with the picture is encoded, never copied) |

Audio formats are m4a (AAC) and wav; a saved `.m4a` is always a sound file (phones list it as music,
and it can be picked again as a song). There is no mp3 export. Audio goes to Music/AutoFlow on
Android.

Settings live in `config/tools.json` (`tts`, `clean`).
