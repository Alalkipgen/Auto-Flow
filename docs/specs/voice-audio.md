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
| On this device (Nara Mini: Shoon, Thazin, Ko Banyar, Htet Myat) | Burmese, free and offline; one voice (≈ 190 MB) downloaded from the picker at a time; Shoon is the default once downloaded (Quick Dub too), the others are choices |
| My voice (VoxCPM2) | A Burmese voice cloned from the user's clip, on Desktop (Linux and Windows on x64) and, as a guarded opt-in, on a phone with at least 7 GB reported (an 8 GB phone) whose every core has dot-product instructions — there only once the clone model has figures from a 10-minute run on a real phone (`phone`), which the card then shows as its memory and speed ("on a test phone"); the phone runs the APK's own llama-tts (`libllamatts.so`) with context 1024 and the clip cut to 6–10 s at its last pause. A ⚠ chip after the other on-device voices, never picked by itself. The switch "This is my voice, or I have permission to use it." turns on Choose a clip; the clip (its first 30 s, at least 10 s, 16 kHz mono) and the voice stay on the device, and Remove deletes the clip (takes already made stay in their jobs). The card says the cost (2.2 GB download, ≈ 5 GB memory, ≈ 106 min for 10 min of speech on the runner) and keeps "Only clone your own voice, or one you have permission to use." in view. Until the user's clip is ready it offers ▶ an example (365 KB, two gate takes cloned from an OpenSLR 80 speaker), labeled as another speaker's voice, not the user's; it stays after the model download. One take at a time, levelled to the clip's loudness (−20 … −14 LUFS), limiter −2.5 dBFS, 0.15 s of silence at the end; no word times (timed as a take without Edge's words) |
| Recorded | Android AAC/M4A, desktop 16-bit mono WAV |
| Imported | any audio file |

- **Voice lock:** model, voice and language of a take; the first take sets it and every later take
  uses exactly it. Changing it lists what would change and asks before re-speaking.
- **Voice cards** (Library → Voices): a character's voice, tone and speed kept for the next project.
- A busy service (429 / 5xx after retries) pauses the job with Resume; a 429 retry delay wins over the
  pacing.

### Word timing

When each syllable of a take (or of a transcribed line) is heard, in the take's own time (`WordTiming`,
`TakeWords`). The units are Burmese syllables as `BurmeseSyllables` cuts them (stacked consonants, kinzi and
medials stay with their syllable), runs of digits, words of other letters and single Chinese or Japanese
characters; spaces and punctuation are not units. The best source there is wins:

1. **Edge word boundaries** — Edge is asked for them (`wordBoundaryEnabled`); each `Path:audio.metadata`
   `WordBoundary` (Offset and Duration in 100 ns ticks) is kept inside the take's WAV, in an `afwd`
   chunk before its sound (`WavWords`). Thiha and Nilar send them (live check 2026-12-10). The first word
   starts where the voice is first heard (the mp3 decoder's delay, at most 150 ms); a word's syllables
   share its time by weight. A take changed after TTS (Elder, a speaker's speed, Cut long pauses) is
   written again without the chunk and falls to 2 or 3.
2. **Heard tokens** (a Burmese take, when the Burmese on-device speech model is downloaded) — the take is
   heard once on the device (`TakeWords.hear`, `TakeHearing`); the heard syllables are aligned to the
   text's (`WordTiming.fromHeard`: edit distance over syllables, a syllable matched by its letters in any
   order, a gap preferred to a change) and take their token's time, the rest spread between them. On the
   Voice Bench sentences this is within 30 ms (Thiha) and 36 ms (Nilar) of Edge's own times, median
   (`docs/perf/on-device-asr-burmese.md`, Uses). Nothing is downloaded or sent for it.
3. **Pauses** (Gemini TTS, a changed Edge take, any recording) — 10 ms frames at least 15 dB below the
   voice's median loudness for at least 60 ms, between the voice's start and end, are matched in order to
   the phrase breaks (`။ ၊ , . ! ?`) nearest the time the weights give them (none further than a sixth of
   the voice or 0.4 s); the text between matched breaks spreads over the voice between them. On the Voice
   Bench sentences this is within 67 ms (Thiha) and 90 ms (Nilar) of Edge's own times, median
   (`WordTimingLiveTest`).
4. **Transcriber tokens** — on-device transcription (SenseVoice, Chinese) keeps each line's tokens as
   `TranscriptLine.words`, in movie time, while the line's text is as it was heard.
5. **Syllables** — anything else: the line's units spread over its time by weight (a stacked consonant or
   kinzi adds most of a syllable; medials, a final, vowel signs and the high tone a little; the creaky dot
   takes a little off).

A take says the speech text (pronunciations and numbers as words); its times are mapped back onto the
written text through `SpokenMap` (`Lexicon.applyMapped`): a replaced stretch lights as one, and times made
for another text are never used. A take's word timing is kept next to it as `<take>.words.json` (made
on first use — a Word karaoke preview, off the main thread, or render; made again when the take says another
text), so project files stay small.

## Media commands

| Use | Shape |
|---|---|
| Sound only | `-vn -c:a copy` (AAC → m4a), else `-c:a aac -b:a 160k`; wav = `pcm_s16le` |
| Replace sound | `-map 0:v:0 -map 1:a:0 -c:v copy -c:a aac -af apad -t <video length>` |
| Add on top | the mix / duck chain on `[0:a]` + the new input; `-c:v copy` |
| Pauses | `silencedetect`, then `atrim` + `concat` |
| Loudness | two-pass `loudnorm` (measure, then encode with the measured values) |
| Every read of the video's sound | source sound alignment: `-itsoffset` when the sound starts first, then `aresample=async=1:first_pts=0` (a sound that does not start with the picture is encoded, never copied) |
| An MPEG-TS/PS video, once after its copy | rewrapped as `source/movie.mkv`: `-map 0:v:0 -map 0:a? -c:v copy -c:a copy`, else `-c:a flac`; refused when neither works |

Audio formats are m4a (AAC) and wav; a saved `.m4a` is always a sound file (phones list it as music,
and it can be picked again as a song). There is no mp3 export. Audio goes to Music/AutoFlow on
Android.

Settings live in `config/tools.json` (`tts`, `clean`).
