# Auto Flow — UI concepts

AI-generated concept images for the Auto Flow redesign. They are visual references only, not final specs and not screenshots of working features.
Project names, timecodes, counts and file sizes are examples. Labels are English; Burmese UI text must be checked in real builds.

## Android

| File | Screen | Notes |
|---|---|---|
| Android/01_Home.webp | Home | Quick Recap, Continue editing, Create project (Recap / Music Video / Dubbing), Quick tools (Voice & Audio, Subtitles), Running job. Tabs: Home / Projects / Library / Jobs. |
| Android/02_Recap_Step1_Source.webp | Recap · Source (1/5) | Split choice Fewer / Normal / More (existing scene density). New work: scene thumbnails. |
| Android/03_Recap_Step3_Voice_List.webp | Recap · Voice (3/5), all blocks | Per-block status, listen, Fix timing / Re-voice / Generate voice. "Voice 1 remaining" shows the request count. |
| Android/04_Recap_Step3_Voice_Block.webp | Recap · Voice (3/5), one block | Source vs output time, script edit, voice lock, Smart Fit warning, selected take + history. New work: take waveform. |
| Android/05_Recap_Step4_Style_Layers.webp | Recap · Style (4/5), Layers | Move/resize layers on the video preview, layer toggles. Captions always on top; Background locked as base. New work: editing on the real preview. |
| Android/06_Recap_Step4_Style_Captions.webp | Recap · Style (4/5), Captions | Presets (Clean / Bold / Boxed / Outline), size, position, color. Check: presets must map to existing caption settings. |
| Android/07_Recap_Step5_Export.webp | Recap · Export (5/5) | Quality chips, pre-export checks (must be real checks; no ETA/quota promises), exact-frame check. |
| Android/08_Jobs.webp | Jobs | Running / Needs you / Finished. Model busy -> Paused -> Resume remaining. Retry, Play / Share / Save. Badge = number of "Needs you" jobs. |
| Android/09_MusicVideo_Shot_Editor.webp | Music Video · Shot sheet | Storyboard, prompt + Ref A/B, versions, manual Flow handoff (Copy prompt / Open Flow / Import video), Accept. |
| Android/10_Settings.webp | Settings | App language (does not change project text or voices), API keys, pronunciation, export defaults, background jobs, storage, backup, privacy, diagnostics. |

## Desktop

| File | Screen | Notes |
|---|---|---|
| Desktop/11_Desktop_Recap_Editor.webp | Desktop Recap editor | Block list / preview / inspector. The multi-track timeline shown is a separate feature, not part of the first desktop pass. |

## Not covered

Story step, Projects, Library, Music Video shot list and assemble, Quick tools screens, Dubbing, empty and error states.

## Repository copies

The files are `.webp` copies that keep the supplied concept numbers, compressed to a maximum long side of 1280 px. Original PNGs are intentionally not committed. These are references, not build evidence; [DESIGN.md](../../DESIGN.md) is the actual contract. `tools/ui-v3-contact-sheets.sh` puts them beside real-build screenshots in CI.
