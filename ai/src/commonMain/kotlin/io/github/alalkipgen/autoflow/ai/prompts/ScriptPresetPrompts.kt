package io.github.alalkipgen.autoflow.ai.prompts

import io.github.alalkipgen.autoflow.core.recap.ScriptCategory
import io.github.alalkipgen.autoflow.core.recap.ScriptPreset
import io.github.alalkipgen.autoflow.core.recap.ScriptTelling
import io.github.alalkipgen.autoflow.core.recap.ScriptTone

/**
 * P11-8c (D-155): the ✨ Write script preset modules, in our own words (R12). One line per chosen part, added after the
 * Style and Register lines of every Recap script prompt (one request or each part), with the one prompt set (C-6). They never
 * change the length: each scene keeps its syllable budget and the target length stays the picker's (D-129).
 * Versioned in `docs/prompts/recap-presets.md` (golden test).
 */
object ScriptPresetPrompts {
    const val VERSION = "presets-1"

    fun category(c: ScriptCategory): String = when (c) {
        ScriptCategory.MOVIE_SERIES -> "Content: a movie or series — follow the main characters and the plot from scene to scene."
        ScriptCategory.ANIME -> "Content: anime — keep character names, powers and special terms the same every time; explain a power or " +
            "a rule of its world in a few words when the plot depends on it."
        ScriptCategory.DOCUMENTARY -> "Content: a documentary — retell its facts and findings accurately; never invent drama, quotes or numbers."
        ScriptCategory.SCIENCE_HISTORY -> "Content: science or history — explain each idea, event and cause clearly and correctly; keep dates " +
            "and numbers as digits."
        ScriptCategory.DIY_COOKING -> "Content: a DIY or cooking video — tell the steps in their order with the tools, materials or " +
            "ingredients; keep amounts and times as digits."
        ScriptCategory.MYSTERY -> "Content: a mystery — give the clues in the order the scenes show them and never reveal the answer " +
            "before the scenes do."
    }

    fun tone(t: ScriptTone): String = when (t) {
        ScriptTone.CASUAL -> "Tone: casual — warm and relaxed, like telling a friend what happened."
        ScriptTone.DOCUMENTARY -> "Tone: documentary — calm, clear and factual, with no exaggeration."
        ScriptTone.DRAMATIC_HOOK -> "Tone: dramatic — build tension and suspense, and end each segment so the listener wants to hear what " +
            "happens next, without talking to the viewer."
    }

    fun telling(t: ScriptTelling): String = when (t) {
        ScriptTelling.TO_THE_POINT -> "Telling: to the point — only what moves the story forward; skip side details and descriptions."
        ScriptTelling.MEDIUM -> "Telling: balanced — the main events plus the reasons and feelings behind them."
        ScriptTelling.CONDENSED -> "Telling: condensed — cover as much of each scene's story as fits, in short, dense sentences with no filler."
    }

    /** The lines a [preset] adds, in this order (Content, Tone, Telling); an empty preset adds none. */
    fun lines(preset: ScriptPreset): List<String> =
        listOfNotNull(preset.category?.let(::category), preset.tone?.let(::tone), preset.telling?.let(::telling))

    /** Every module in order — the text block of `docs/prompts/recap-presets.md`. */
    fun catalog(): String = (ScriptCategory.entries.map(::category) + ScriptTone.entries.map(::tone) + ScriptTelling.entries.map(::telling))
        .joinToString("\n")
}
