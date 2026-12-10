package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.text.WordSpan
import io.github.alalkipgen.autoflow.core.text.WordTiming
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A Word karaoke step: from [atMs] (output time, whole centiseconds) the overlay's text from [textFrom] on is lit, up to the next step. */
@Serializable
@SerialName("KaraokeStep")
data class KaraokeStep(val textFrom: Int, val atMs: Long)

/**
 * Word karaoke (docs/specs/subtitles.md, Word karaoke): each syllable of a caption lights up when it is heard — lit in
 * the caption colour, not yet in the caption colour at Line karaoke's dim. One step per [WordTiming.units] unit, so a
 * step never falls inside a Burmese syllable; the spaces and marks after a unit light with it, and the text before a
 * part's first unit with that unit. The `.ass` writes the steps as `\k` (a step, not a sweep: `ေ` and `ြ` are drawn
 * left of their consonant) and the preview draws the same steps.
 */
object WordKaraoke {
    /** The unlit text's colour: [colour] (`#RRGGBB`) at Line karaoke's alpha. */
    fun dim(colour: String): String = ProjectRender.KARAOKE_DIM + colour.removePrefix("#").takeLast(6)

    /**
     * The steps of each of [parts] — [cue]'s text cut as `SubtitleBurn.parts` cuts it, in order — from [spans] (over
     * [cue]'s text, output time): a unit lights at the start of the first span that reaches it, never before the unit
     * before it, inside its part's time. Null when the parts do not hold the cue's units in order (nothing is lit then).
     */
    fun steps(cue: SrtCue, parts: List<SrtCue>, spans: List<WordSpan>): List<List<KaraokeStep>>? {
        val units = WordTiming.units(cue.text)
        if (units.isEmpty() || spans.isEmpty()) return null
        var last = Long.MIN_VALUE
        val starts = units.map { u -> maxOf(last, spans.firstOrNull { it.textTo > u.first }?.startMs ?: spans.last().endMs).also { last = it } }
        var k = 0
        val out = parts.map { p ->
            WordTiming.units(p.text).mapIndexed { j, u ->
                if (k >= units.size || cue.text.substring(units[k]) != p.text.substring(u)) return null
                KaraokeStep(if (j == 0) 0 else u.first, starts[k++].coerceIn(p.startMs, p.endMs) / 10 * 10)
            }
        }
        return out.takeIf { k == units.size }
    }

    /** How much of [o]'s text is lit at [positionMs]: up to the first step not reached yet; all of it without steps. */
    fun litTo(o: Overlay, positionMs: Long): Int = o.karaoke.firstOrNull { it.atMs > positionMs }?.textFrom ?: o.text.length
}
