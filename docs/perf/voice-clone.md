# Voice clone (VoxCPM2) — gate

A creator's own voice instead of the Edge voices every recap app uses: VoxCPM2 clones a voice from a short reference
clip, with no transcript. The load check ([voice-clone-load-check.md](voice-clone-load-check.md)) found that mainline
llama.cpp builds it and clones a Burmese voice that reads back as the same words, at 3.85 GB peak with the BF16
mmproj. This page is the gate, its bars fixed before the run.

## The model and the engine

- [VoxCPM2](https://huggingface.co/openbmb/VoxCPM2) (revision `7936080b`), Apache-2.0, about 2B; 48 kHz.
- Mainline llama.cpp `e43fe3ba` (2026-12-11), `llama-tts`, CPU only, static (`tools/llama-tts-build.sh`); one program
  run per line, as the app would run it (`-c 2048`, every core, seed 42).
- The backbone in **Q4_K_M**, quantized from ggml-org's BF16 GGUF (revision `7ea3060b`). The mmproj (LocEnc, LocDiT,
  the residual LM) in **Q8_0**, converted from the original weights with llama.cpp's converter (the AudioVAE stays
  F32), the one try left to bring the peak under 3 GB for phones; if the converter cannot make it, ggml-org's BF16
  mmproj (2.01 GB) runs instead and the run says so. Both files go onto `models-1` with their SHA-256.

## Gate (bars fixed before the run)

Workflow `voice-clone.yml` (push a change to `.github/voice-clone-run.txt`): `tools/voice-clone-takes.py` makes the
takes and the measures, no AI calls; `NaraMiniBenchLiveTest` (the takes' JSON says `gate: clone`) has Edge Thiha and
Nilar speak the same lines, measures every take, reads all of them back through Gemini the app's way (10 clips a
request), and `CloneGate` gives each reference voice its verdict.

| Check | Bar |
|---|---|
| Reference voices | Two speakers of OpenSLR 80 (Burmese, CC BY-SA 4.0, bench only): 7712 and 5903, 20–30 s of each speaker's first lines. The owner's voice joins when a clip is given; FLEURS names no speakers, so it cannot give the same speaker's other clips |
| Text | The 25 lines of the voice gate: the five Voice Bench sentences (1–5), numbers, dates and money (6–19), Latin names (20–25) |
| Says the words right | Mean read-back syllable error on lines 1–5 **≤ the worse Edge voice's + 3 points** in the same run. Lines 6–25 are reported for information: the clone gets the text as written, with no numbers-as-words frontend |
| Sounds like the reference | Voice match: the mean speaker-embedding cosine (WeSpeaker ResNet34, sherpa-onnx, bench only) between the reference and each take; bar = the midpoint between the same speaker's other real lines (up to five) and the Edge Voice Bench takes, each against the same reference |
| AudioCheck | No more warnings over the 25 takes than the Edge voice with more |
| Memory | Peak memory recorded; **≤ 3 GB** keeps it on Android, above it the clone is Desktop only |
| Speed | Real-time factor recorded (4-core runner); phone figure non-blocking |
| Stability | 10 minutes of sound, one program run per line, with no crash or out-of-memory, on each CPU build: x64 (Desktop) and arm64 with and without dot-product instructions (the flags of the two Android builds; run on an arm64 Linux runner) |

Verdict per reference voice: every bar → **pass**; within 6 points on lines 1–5, closer to the reference than Edge,
at most 3 warnings more than Edge and stable → **floor** (a ⚠ choice); else **fail**. The gate's verdict is the worst
of its reference voices: pass → a choice; floor → a ⚠ choice; fail → the Howard fallback, one trial.

## Results

### First run (2026-12-12, run 48894938400; scored again in 48903552816)

| Voice | Voice Bench lines 1–5 (bar) | Numbers / Latin (information) | AudioCheck (bar) | Voice match (bar) | Peak | RTF | Verdict |
|---|---|---|---|---|---|---|---|
| clone-5903 | 0.4 % (5.2 %) | 3.2 % / 19.5 % | 22 (1) | 0.781 (0.490) | 4945 MB | 10.55 | FAIL |
| clone-7712 | 2.9 % (5.2 %) | 7.6 % / 0.0 % | 6 (1) | 0.752 (0.524) | 5139 MB | 10.19 | FAIL |
| Edge Thiha | 1.6 % | 8.3 % / 20.7 % | 1 | | | | |
| Edge Nilar | 2.2 % | 20.0 % / 0.0 % | 0 | | | | |

- **Says the words right and sounds like the reference:** both voices pass with room (the same speaker's real lines
  score 0.850 / 0.849 against the reference, the Edge takes 0.129 / 0.199).
- **AudioCheck fails:** clone-5903's takes peak at −1.0 to −0.2 dBTP (21 PEAK, one CUT_OFF: the take ends on its last
  sample); clone-7712's vary in loudness by up to 4.4 LU (LOUDER / QUIETER). The model writes its takes at the level
  of the reference, with no headroom and no tail.
- **10 minutes, one program run per line:** no crash on any build — x64 601 s of sound at real-time factor 13.2, peak
  4945 MB; arm64 with dot-product 601 s at 9.9, peak 5198 MB; arm64 without 600 s at 17.2, peak 4333 MB. Above 3 GB
  on every build, so the clone is Desktop only.

### Fix round

The one fix round levels every take as the app will level a clone take, before AudioCheck: to its voice's median
loudness (kept within −20 … −14 LUFS), a limiter at −2.5 dBFS and 0.15 s of silence at the end
(`tools/voice-clone-takes.py`, `level`). The takes themselves are the first run's (`reuse = 48894938400`): the model,
the engine and the lines are unchanged. On the first run's takes the levelled peaks are −2.0 / −2.3 dBTP at most and
every take is within 0.5 LU of its voice's median.

### Fix round result (2026-12-12, run 48923638849): floor — a ⚠ choice, Desktop only

| Voice | Voice Bench lines 1–5 (bar) | Numbers / Latin (information) | AudioCheck (bar) | Voice match (bar) | Peak | RTF | Verdict |
|---|---|---|---|---|---|---|---|
| clone-5903 | 5.7 % (4.6 %) | 12.9 % / 10.7 % | 0 (1) | 0.781 (0.490) | 4945 MB | 10.55 | **FLOOR** |
| clone-7712 | 2.4 % (4.6 %) | 6.5 % / 0.0 % | 0 (1) | 0.752 (0.524) | 5139 MB | 10.19 | **PASS** |
| Edge Thiha | 1.6 % | 16.9 % / 0.0 % | 1 | | | | |
| Edge Nilar | 0.4 % | 16.7 % / 4.7 % | 0 | | | | |

- **AudioCheck passes:** no warning on either voice's 25 levelled takes (Edge Thiha has one, line 21 LOUDER 3.8 LU).
- **Says the words right:** the same takes, only levelled, were read back again: clone-7712 passes (2.4 %);
  clone-5903 reads 5.7 % against a bar of 4.6 % (the better Edge read back this time, so the bar fell from 5.2 %) —
  within 6 points, so the floor. Over five lines one misheard word moves the mean by several points, so the read
  back's own spread is about as large as the miss.
- **Sounds like the reference** and **stable**: unchanged from the first run (the same takes and 10 minutes).
- Verdict: the worst of the two voices, **floor**. Voice cloning is offered as a ⚠ choice after the other voices,
  never a default, and Desktop only (peak 4.3–5.2 GB on every build, above 3 GB).

### Short settings for a phone (fixed 2026-12-12, before the run)

The fix round peaked at 4.3–5.2 GB, so the clone is Desktop only. One run measures the two levers left (the Q8_0
mmproj is already used): the program's context `-c 1024` instead of 2048, and each reference cut to 6–10 s at its
last pause (`context = 1024`, `ref = 6-10` in the run file). The gate is the same in full — read back, voice match,
AudioCheck and the 10 minutes on x64 and both arm64 builds — since a shorter reference can lower the voice match and a
shorter context can cut long lines. Each take also records the share of its time spent loading the model.

| Result | Outcome |
|---|---|
| pass or floor **and** the arm64 peak ≤ 3 GB | Android gets the clone with the short settings (Desktop moves to the same); the APK carries only the CPU builds within the speed guard (≤ 120 min per 10 min of speech) |
| else | Desktop keeps VoxCPM2 as it is; the Android clone is the owner's choice of a guarded opt-in or none |

If loading takes over 30 % of a take and the program can read several lines in one run, that switch is made in the
same change.

### Howard 0.6B on qwentts.cpp (fixed 2026-12-12, before the run)

Howard 0.6B (Apache-2.0, a Burmese / English fine-tune of Qwen3-TTS 12 Hz 0.6B Base) with qwentts.cpp's `qwen-tts`
(MIT, revision 2edb35f8 — the one Howard's GGUFs were made and checked with) is the only other engine allowed for
cloning, and only as a replacement: never both engines. Files: the Q4_K_M talker (629 MB) and the Q8_0 codec
(291 MB), checked against the model card's SHA-256. The program is built static per CPU build (`tools/qwen-tts-build.sh`)
and run once per line like `llama-tts`, with the reference as 24 kHz mono and Howard's own sampling settings
(temperature 0.65, top-p 0.90, sub-temperature 0.15, seed 42). The stock program clones from the reference's speaker
embedding alone (no transcript); the transcript-conditioned mode needs a patch to the program and is tried only as
the fix round if the voice match misses. Workflow `howard-clone.yml` (push a change to `.github/howard-clone-run.txt`)
runs the same gate as above: the same two reference voices, 25 lines, read back, voice match, AudioCheck and 10
minutes on x64 and both arm64 builds.

| Result | Outcome |
|---|---|
| pass or floor **and** the arm64 peak ≤ 3 GB **and** within the speed guard | Howard replaces VoxCPM2 on both platforms; the llama.cpp program and VoxCPM2 are removed |
| else | the short-settings result above decides |

### Short settings result (2026-12-12, run 48996601906): above 3 GB on every build

| Voice | Voice match (bar) | Peak | RTF |
|---|---|---|---|
| clone-5903 (reference 10.0 s) | 0.766 (0.491) | 3766 MB | 8.44 |
| clone-7712 (reference 9.5 s) | 0.740 (0.526) | 3766 MB | 7.96 |

- **10 minutes, one program run per line:** no crash on any build — x64 601 s of sound at real-time factor 8.37
  (84 min per 10 min), peak 3766 MB; arm64 with dot-product 601 s at 7.57 (76 min), peak 4018 MB; arm64 without
  604 s at 13.45 (135 min), peak 3151 MB.
- **Read back, scored later on the same takes (run 49035835400, `reuse = 48996601906`):** two scorings gave
  clone-5903 0.4 % then 5.7 % and clone-7712 3.8 % then 1.8 % syllable error on the Voice Bench lines — Gemini's read
  back moves by a few points between scorings of the same takes. The Edge bar was not computed: Edge Thiha's batch was
  blocked as SAFETY in the first scoring and the daily quota ran out in the second (Edge Nilar read 3.4 % in the
  first); the full settings' gate bar was 4.6 %. AudioCheck 0 / 1 against a bar of 1 (one lead silence of 0.6 s).
- **Verdict:** above 3 GB on every build, so the first row is out. Quality stays at the full settings' level — voice
  match and AudioCheck pass, the read back is around the full settings' 5.7 % against 4.6 % — so the Android opt-in
  keeps the same ⚠ less clear label. The program prints no load time, so the load share was not measured.

### Howard results

**First run (2026-12-12, run 48996949034): voice match fails.** The stock program clones from the reference's speaker
embedding: voice match 0.207 / 0.317 against bars of 0.487 / 0.526 — the takes do not sound like the reference
speakers. Peak 3275 MB; 10 minutes at real-time factor 2.37 on x64, 4.35 on arm64 with dot-product (peak 3329 MB) and
5.15 without. Not read back.

**The model card's way (2026-12-12, run 49004763929): runaway takes.** A short recording (whole lines up to 11 s, 24 kHz)
and its words, through the patch Howard's card gives for qwentts.cpp: voice match 0.506 / 0.667 passes, but on lines
with digits the talker ran on to the frame limit or fell silent, so AudioCheck gave 21 / 14 warnings; peak 3732 MB, x64
10 minutes at 3.85 (peak 3708 MB). The read back did not finish (Gemini timed out); the arm64 runs were stopped.

**Fix round (2026-12-12, run 49015636366): fail — read back, AudioCheck and speed.** The lines as the app speaks
them (numbers as words, [voice-bench/clone-spoken.my.txt](voice-bench/clone-spoken.my.txt)), a frame cap per take
(40 + 3 per letter, at 12.5 frames a second) with one more try at the next seed, the talker's context cut to 1024
positions, and the mapped model files released once copied (`tools/qwen-tts-release-pages.patch`; on a local take
peak 2.0 GB instead of 2.7 GB, the same sound, 2.5 % slower).

| Voice | Voice Bench lines 1–5 (bar) | Numbers / Latin (information) | AudioCheck (bar) | Voice match (bar) | Peak | RTF | Verdict |
|---|---|---|---|---|---|---|---|
| clone-5903 (reference 10.8 s) | 20.4 % (7.8 %) | 17.8 % / 43.0 % | 14 (1) | 0.591 (0.485) | 2206 MB | 4.39 | FAIL |
| clone-7712 (reference 10.0 s) | 0.4 % (7.8 %) | 6.7 % / 11.8 % | 5 (1) | 0.743 (0.522) | 2213 MB | 4.06 | FAIL |
| Edge Thiha | 1.8 % | 18.6 % / 19.2 % | 1 | | | | |
| Edge Nilar | 4.8 % | 17.3 % / 2.7 % | 0 | | | | |

- **Says the words right:** clone-7712 passes (0.4 %); clone-5903 reads back at 20.4 %, past the floor (bar + 6
  points). **AudioCheck fails** on both: most warnings are LEAD — a take starts with 0.6–5.2 s of silence — with one
  QUIETER and one FAST. No take reached its frame cap, so none was made again. **Sounds like the reference** on both.

- **10 minutes, one program run per line:** no crash on any build — x64 600 s of sound at real-time factor 7.35
  (74 min per 10 min), peak 2161 MB; arm64 with dot-product 604 s at 13.08 (131 min), peak 2171 MB; arm64 without
  605 s at 14.16 (142 min), peak 2168 MB.
- **Why it is slow:** in a local profile of one take (one thread, 4.1 s of sound in 62.5 s) the codec decode takes
  67 %: like the upstream pipeline it decodes the reference's codes (up to 144 frames) ahead of the new ones and
  drops their sound. Loading is about 7 %, under the 30 % that would switch to several lines per run.
- **Verdict:** fail — on the read back and AudioCheck, and no arm64 build is within the speed guard (≤ 120 min per
  10 min), though it stays under 3 GB. The first row fails and Howard is not used; the fix round is spent, so there is
  no further run. The short-settings result decides:
  above 3 GB, so the Android clone is the owner's choice, made before the runs — VoxCPM2 as a guarded opt-in (below).

### Android opt-in (the owner's choice, 2026-12-13)

VoxCPM2 with the short settings (`-c 1024`, reference cut to 6–10 s at its last pause), only on a phone with at least
8 GB of memory (twice the 4018 MB peak) and a CPU with dot-product instructions (the one arm64 build within the speed
guard, 76 min per 10 min); every other phone does not see it. The program is the arm64 dot-product build, packed into
the APK like ffmpeg. The short settings' takes were read back and checked again (Short settings result above), and a
phone lists the voice only after the 10-minute run completes on a real phone without being killed and its figures
are in `config/models.json`.

## In the app

- **Where:** Desktop, as **My voice** after the other Burmese voices, marked ⚠ less clear; on a phone only as the
  guarded opt-in (below). The choice asks the
  user to confirm the voice is theirs or that they may use it, then takes up to 30 s of a sound or video file they
  pick (at least 10 s), turned into a 16 kHz mono reference clip that stays on the device; Remove on the same card
  deletes it. The two model files (2.16 GB) and this system's program download from that card; its Detail sheet shows
  the read back (5.7 %, bar 4.6 %) and the voice match of the closer call (0.75, bar 0.52).
- **An example first:** the card plays an example before the user's clip: clone-5903's Voice Bench lines 1 and 5
  from the first run (48894938400), one gain putting the louder peak at −3 dBFS (`tools/voice-sample.py`), mirrored
  as `voxcpm2.sample.wav` (365 KB) and labeled as cloned from another speaker (OpenSLR 80, CC BY-SA 4.0), not the user.
- **The program:** the release build of the same llama.cpp line, b13171, packed per system from the release archive
  with its LICENSE (`tools/llama-tts-pack.py`, mirrored to `models-1`), not the gate's own build. A check on the
  release: it runs the Q4_K_M backbone with the Q8_0 mmproj into 48 kHz WAV; three Voice Bench lines read back
  through Nara SAR at 1.8 / 3.8 / 2.8 % syllable error; started from the model folder with relative paths and the
  line in a file (`-f`), its takes match the line given on the command line (`-p`) byte for byte; peak 4.08 GB.
- **Each take:** one program run per line, one take at a time across the app, levelled as in the fix round: to the
  reference clip's loudness kept within −20 … −14 LUFS, a limiter at −2.5 dBFS and 0.15 s of silence at the end. The
  program gives no word times, so the takes are timed like any voice without them.
- **On a phone:** listed only where `/proc/meminfo` reports at least 7 GB (an 8 GB phone) and every core in
  `/proc/cpuinfo` has `asimddp`, and only once the clone model in `config/models.json` has `phone` figures from the
  10-minute run on a real phone; the card then shows the phone's peak and minutes, naming that phone. The program is
  the APK's `libllamatts.so` (`tools/llama-tts-android.sh`, run from the native library folder), with `-c 1024` and
  the clip cut to 6–10 s at its last pause (`myvoice-short.wav` beside it, deleted with it). The memory check on the
  card uses the phone's peak like any model.
- **The phone run:** Self-test (Settings → About → long-press the version) → **My voice: 10 minutes**. On a phone
  that fits, it downloads the clone model unless it is here, takes the model's own example (converted to 16 kHz
  mono) as the reference clip and speaks the gate's lines (`sentences.my.txt` then `tts-lines.my.txt`, in turn) with
  the APK's program and the short settings until 10 minutes of speech are made or three takes failed. Minutes per 10
  minutes are counted as the gate counts them (every take's time over the speech made, × 10), and the peak is the
  program's highest `VmHWM`, read every 0.25 s while it runs. Only a run with 10 minutes, no failed take and a peak
  ends its report (`selftest-clone/clone-10min.md`, beside `first-take.wav`) with the `phone` line to copy into the
  clone model's entry.
- **Systems:** Linux needs `libgomp1` and OpenSSL 3. On Windows the program needs the Visual C++ runtime DLLs; the
  app's own Java runtime ships them in `runtime\bin`, and the installer check fails if one is missing. The Windows
  program was checked only by that installer check, not with a take.
