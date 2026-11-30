# Recap script presets (P11-8c)

Version: `presets-1` · decision D-155 · spec next-level.md §7 P11-8c · code `ai/prompts/ScriptPresetPrompts.kt`

The ✨ Write script options offer three optional parts — **Content** (6), **Tone** (3) and **Telling** (3). Each part the
user picks adds its one line below to every Recap script prompt (the one request, or every part of a long recap), right
after the Style and Register lines, with the v1 and the v2 prompts alike. "AI decides" (nothing picked) adds no line, so the
prompt is exactly the one of before. The modules never change the length: each scene keeps its syllable budget and the
target length stays the picker's (D-129). Written in our own words (R12); the golden test `ScriptPresetsFileTest` keeps
this file and the code word for word the same.

```text
Content: a movie or series — follow the main characters and the plot from scene to scene.
Content: anime — keep character names, powers and special terms the same every time; explain a power or a rule of its world in a few words when the plot depends on it.
Content: a documentary — retell its facts and findings accurately; never invent drama, quotes or numbers.
Content: science or history — explain each idea, event and cause clearly and correctly; keep dates and numbers as digits.
Content: a DIY or cooking video — tell the steps in their order with the tools, materials or ingredients; keep amounts and times as digits.
Content: a mystery — give the clues in the order the scenes show them and never reveal the answer before the scenes do.
Tone: casual — warm and relaxed, like telling a friend what happened.
Tone: documentary — calm, clear and factual, with no exaggeration.
Tone: dramatic — build tension and suspense, and end each segment so the listener wants to hear what happens next, without talking to the viewer.
Telling: to the point — only what moves the story forward; skip side details and descriptions.
Telling: balanced — the main events plus the reasons and feelings behind them.
Telling: condensed — cover as much of each scene's story as fits, in short, dense sentences with no filler.
```
